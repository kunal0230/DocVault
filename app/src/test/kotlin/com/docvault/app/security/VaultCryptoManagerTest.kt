package com.docvault.app.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class VaultCryptoManagerTest {

  private fun testCrypto(): VaultCryptoManager {
    val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    return VaultCryptoManager(
      object : MasterKeyProvider {
        override fun getOrCreateKey(): SecretKey = key
      },
    )
  }

  @Test
  fun multiChunkStreamRoundTripPreservesExactBytes() {
    val crypto = testCrypto()
    // 200 KB spans 4 encrypted chunks (64 KB chunk size)
    val payload = ByteArray(200_000) { i -> ((i * 31 + 7) and 0xFF).toByte() }
    val encrypted = ByteArrayOutputStream()
    crypto.encryptStream(payload.inputStream(), encrypted)

    val cipherBytes = encrypted.toByteArray()
    assertTrue(cipherBytes.size > payload.size)
    assertEquals('D'.code.toByte(), cipherBytes[0])
    assertEquals('V'.code.toByte(), cipherBytes[1])
    assertEquals('E'.code.toByte(), cipherBytes[2])
    assertEquals('1'.code.toByte(), cipherBytes[3])

    val decrypted = ByteArrayOutputStream()
    crypto.decryptStream(cipherBytes.inputStream(), decrypted)
    assertArrayEquals(payload, decrypted.toByteArray())
  }

  @Test
  fun emptyStreamRoundTrip() {
    val crypto = testCrypto()
    val encrypted = crypto.encryptBytes(ByteArray(0))
    val decrypted = ByteArrayOutputStream()
    crypto.decryptStream(encrypted.inputStream(), decrypted)
    assertEquals(0, decrypted.size())
  }

  @Test(expected = AEADBadTagException::class)
  fun tamperedCiphertextFailsGcmAuthentication() {
    val crypto = testCrypto()
    val payload = "Sensitive Aadhaar & PAN data".toByteArray()
    val encrypted = crypto.encryptBytes(payload).copyOf()
    // Flip a byte near the end inside the authenticated ciphertext/tag
    encrypted[encrypted.size - 5] = (encrypted[encrypted.size - 5].toInt() xor 0x55).toByte()

    crypto.decryptStream(encrypted.inputStream(), ByteArrayOutputStream())
  }

  @Test(expected = AEADBadTagException::class)
  fun truncatedMultiChunkStreamFailsAuthentication() {
    val crypto = testCrypto()
    val payload = ByteArray(90_000) { it.toByte() }
    val encrypted = crypto.encryptBytes(payload)
    // Cut off trailing chunk so isFinal is missing
    val truncated = encrypted.copyOf(encrypted.size / 2)

    crypto.decryptStream(truncated.inputStream(), ByteArrayOutputStream())
  }

  @Test
  fun stringEncryptDecryptAndLegacyPlaintextPassthrough() {
    val crypto = testCrypto()
    val secret = "ABCDE1234F"
    val encrypted = crypto.encryptString(secret)
    assertTrue(crypto.isEncryptedString(encrypted))
    assertFalse(encrypted.contains(secret))
    assertEquals(secret, crypto.decryptString(encrypted))

    // Already encrypted value isn't double-encrypted
    assertEquals(encrypted, crypto.encryptString(encrypted))

    // Blank / null passthrough
    assertNull(crypto.decryptString(null))
    assertEquals("", crypto.encryptString(""))
    assertEquals("", crypto.decryptString(""))

    // Legacy plaintext DB row still readable
    assertFalse(crypto.isEncryptedString(secret))
    assertEquals(secret, crypto.decryptString(secret))
  }

  @Test
  fun legacyPlaintextFileStillReadable() {
    val crypto = testCrypto()
    val tmp = File.createTempFile("legacy_docvault_", ".txt")
    try {
      val content = "Legacy unencrypted PDF bytes".toByteArray()
      tmp.writeBytes(content)
      assertFalse(crypto.isEncryptedFile(tmp))
      assertArrayEquals(content, crypto.decryptFileToBytes(tmp))
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun envelopeKeyProviderPersistsAcrossReloadsAndMigratesLegacyKey() {
    val dir = kotlin.io.path.createTempDirectory("docvault_env_").toFile()
    try {
      val kek = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
      val kekProvider = object : MasterKeyProvider {
        override fun getOrCreateKey(): SecretKey = kek
      }
      val legacyDek = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
      val legacyProvider = object : MasterKeyProvider {
        override fun getOrCreateKey(): SecretKey = legacyDek
      }

      // 1) Encrypt a file with legacy direct key
      val legacyFile = File(dir, "legacy.pdf")
      val originalBytes = "Aadhaar PDF Content".toByteArray()
      VaultCryptoManager(legacyProvider).apply {
        originalBytes.inputStream().use { inp ->
          legacyFile.outputStream().use { out -> encryptStream(inp, out) }
        }
      }

      // 2) Create envelope crypto manager, verify it re-encrypts legacy file to wrapped DEK
      val env1 = EnvelopeMasterKeyProvider(dir, kekProvider)
      val envCrypto1 = VaultCryptoManager(env1, legacyKeyProvider = legacyProvider)
      assertTrue(envCrypto1.reencryptFromLegacyKeyIfNeeded(legacyFile))
      assertFalse(envCrypto1.reencryptFromLegacyKeyIfNeeded(legacyFile))

      // 3) Reload envelope provider from disk (fresh instance) and decrypt
      val env2 = EnvelopeMasterKeyProvider(dir, kekProvider)
      val envCrypto2 = VaultCryptoManager(env2)
      assertArrayEquals(originalBytes, envCrypto2.decryptFileToBytes(legacyFile))
    } finally {
      dir.deleteRecursively()
    }
  }
}
