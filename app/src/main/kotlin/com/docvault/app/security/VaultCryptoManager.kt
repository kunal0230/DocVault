package com.docvault.app.security

import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface MasterKeyProvider {
  fun getOrCreateKey(): SecretKey
}

class AndroidKeyStoreKeyProvider(
  private val keyAlias: String = "docvault_master_key_v1",
  private val preferStrongBox: Boolean = false,
) : MasterKeyProvider {

  override fun getOrCreateKey(): SecretKey {
    val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = ks.getKey(keyAlias, null) as? SecretKey
    if (existing != null) return existing

    synchronized(this) {
      val recheck = ks.getKey(keyAlias, null) as? SecretKey
      if (recheck != null) return recheck

      val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
      val specBuilder =
        KeyGenParameterSpec.Builder(
          keyAlias,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .setRandomizedEncryptionRequired(true)

      if (preferStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        specBuilder.setIsStrongBoxBacked(true)
      }

      return try {
        keyGen.init(specBuilder.build())
        keyGen.generateKey()
      } catch (_: Exception) {
        // Fallback to TEE-backed AndroidKeyStore if StrongBox is unavailable/busy
        val fallbackSpec =
          KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
          )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGen.init(fallbackSpec)
        keyGen.generateKey()
      }
    }
  }

  companion object {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    fun hasStrongBox(pm: PackageManager): Boolean {
      return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        pm.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
    }
  }
}

class EnvelopeMasterKeyProvider(
  private val storageDir: File,
  private val kekProvider: MasterKeyProvider,
  private val dekFileName: String = ".vault_dek.bin",
) : MasterKeyProvider {

  @Volatile private var cachedDek: SecretKey? = null

  override fun getOrCreateKey(): SecretKey {
    cachedDek?.let { return it }
    synchronized(this) {
      cachedDek?.let { return it }
      storageDir.mkdirs()
      val dekFile = File(storageDir, dekFileName)
      val kek = kekProvider.getOrCreateKey()
      val resolved =
        if (dekFile.exists() && dekFile.length() > 16) {
          unwrapDek(dekFile, kek)
        } else {
          createAndWrapDek(dekFile, kek)
        }
      cachedDek = resolved
      return resolved
    }
  }

  private fun createAndWrapDek(dekFile: File, kek: SecretKey): SecretKey {
    val dekBytes =
      KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().encoded
    val tmp = File(storageDir, "$dekFileName.tmp")
    return try {
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, kek)
      val iv = cipher.iv
      val wrapped = cipher.doFinal(dekBytes)
      FileOutputStream(tmp).use { out ->
        DataOutputStream(out).use { dos ->
          dos.writeInt(iv.size)
          dos.write(iv)
          dos.writeInt(wrapped.size)
          dos.write(wrapped)
          dos.flush()
        }
      }
      if (!tmp.renameTo(dekFile)) {
        tmp.copyTo(dekFile, overwrite = true)
        tmp.delete()
      }
      SecretKeySpec(dekBytes, "AES")
    } finally {
      dekBytes.fill(0)
      if (tmp.exists()) tmp.delete()
    }
  }

  private fun unwrapDek(dekFile: File, kek: SecretKey): SecretKey {
    val rawDek =
      DataInputStream(FileInputStream(dekFile)).use { dis ->
        val ivLen = dis.readInt()
        require(ivLen in 12..32) { "Invalid wrapped DEK IV length" }
        val iv = ByteArray(ivLen)
        dis.readFully(iv)
        val wrappedLen = dis.readInt()
        require(wrappedLen in 32..256) { "Invalid wrapped DEK length" }
        val wrapped = ByteArray(wrappedLen)
        dis.readFully(wrapped)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(128, iv))
        cipher.doFinal(wrapped)
      }
    return try {
      SecretKeySpec(rawDek, "AES")
    } finally {
      rawDek.fill(0)
    }
  }
}

class VaultCryptoManager(
  private val keyProvider: MasterKeyProvider,
  private val legacyKeyProvider: MasterKeyProvider? = null,
) {

  fun isEncryptedFile(file: File): Boolean {
    if (!file.exists() || file.length() < MAGIC_BYTES.size) return false
    return runCatching {
      FileInputStream(file).use { input ->
        val header = ByteArray(MAGIC_BYTES.size)
        val read = input.read(header)
        read == MAGIC_BYTES.size && header.contentEquals(MAGIC_BYTES)
      }
    }.getOrDefault(false)
  }

  fun encryptStream(input: InputStream, output: OutputStream) {
    val key = keyProvider.getOrCreateKey()
    val dos = DataOutputStream(output)
    dos.write(MAGIC_BYTES)
    dos.writeInt(CHUNK_SIZE)

    val buffer = ByteArray(CHUNK_SIZE)
    var chunkIndex = 0L
    var pendingChunk: ByteArray? = null

    while (true) {
      val read = readFullChunk(input, buffer)
      if (read <= 0) break
      val current = buffer.copyOf(read)
      pendingChunk?.let { prev ->
        writeEncryptedChunk(dos, key, prev, chunkIndex++, isFinal = false)
      }
      pendingChunk = current
    }

    val finalData = pendingChunk ?: ByteArray(0)
    writeEncryptedChunk(dos, key, finalData, chunkIndex, isFinal = true)
    dos.flush()
  }

  fun decryptStream(input: InputStream, output: OutputStream) {
    decryptStreamWithKey(input, output, keyProvider.getOrCreateKey())
  }

  private fun decryptStreamWithKey(input: InputStream, output: OutputStream, key: SecretKey) {
    val dis = DataInputStream(input)
    val magic = ByteArray(MAGIC_BYTES.size)
    val magicRead = readFullChunk(dis, magic)
    if (magicRead != MAGIC_BYTES.size || !magic.contentEquals(MAGIC_BYTES)) {
      throw AEADBadTagException("Missing DocVault encrypted header")
    }
    val chunkSize = dis.readInt()
    if (chunkSize <= 0 || chunkSize > 1024 * 1024) {
      throw AEADBadTagException("Invalid chunk size")
    }

    var chunkIndex = 0L
    while (true) {
      val iv = ByteArray(GCM_IV_LENGTH)
      val ivRead = readFullChunk(dis, iv)
      if (ivRead == 0) {
        throw AEADBadTagException("Truncated encrypted file (missing final chunk)")
      }
      if (ivRead != GCM_IV_LENGTH) {
        throw AEADBadTagException("Corrupted IV header")
      }
      val flags = dis.readByte().toInt()
      val isFinal = flags == 1
      val cipherLen = dis.readInt()
      if (cipherLen < GCM_TAG_BITS / 8 || cipherLen > chunkSize + 64) {
        throw AEADBadTagException("Invalid encrypted chunk length")
      }
      val cipherBytes = ByteArray(cipherLen)
      val bodyRead = readFullChunk(dis, cipherBytes)
      if (bodyRead != cipherLen) {
        throw AEADBadTagException("Truncated encrypted chunk")
      }

      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
      cipher.updateAAD(buildChunkAad(chunkIndex, isFinal))
      val plain = cipher.doFinal(cipherBytes)
      if (plain.isNotEmpty()) {
        output.write(plain)
      }
      chunkIndex++
      if (isFinal) break
    }
    output.flush()
  }

  fun encryptBytes(plainBytes: ByteArray): ByteArray {
    val baos = ByteArrayOutputStream(plainBytes.size + 64)
    plainBytes.inputStream().use { encryptStream(it, baos) }
    return baos.toByteArray()
  }

  fun reencryptFromLegacyKeyIfNeeded(file: File): Boolean {
    val legacy = legacyKeyProvider ?: return false
    if (!isEncryptedFile(file)) return false
    if (canDecryptFirstChunk(file, keyProvider.getOrCreateKey())) return false
    val legacyKey = runCatching { legacy.getOrCreateKey() }.getOrNull() ?: return false
    if (!canDecryptFirstChunk(file, legacyKey)) return false

    val plainTmp = File(file.parentFile, "${file.name}.migplain.tmp")
    val reencTmp = File(file.parentFile, "${file.name}.migenc.tmp")
    try {
      FileInputStream(file).use { input ->
        FileOutputStream(plainTmp).use { out ->
          decryptStreamWithKey(input, out, legacyKey)
        }
      }
      FileInputStream(plainTmp).use { input ->
        FileOutputStream(reencTmp).use { out ->
          encryptStream(input, out)
          out.fd.sync()
        }
      }
      file.delete()
      if (!reencTmp.renameTo(file)) {
        reencTmp.copyTo(file, overwrite = true)
        reencTmp.delete()
      }
      return true
    } finally {
      plainTmp.delete()
      reencTmp.delete()
    }
  }

  private fun canDecryptFirstChunk(file: File, key: SecretKey): Boolean {
    return runCatching {
      DataInputStream(FileInputStream(file)).use { dis ->
        val magic = ByteArray(MAGIC_BYTES.size)
        dis.readFully(magic)
        if (!magic.contentEquals(MAGIC_BYTES)) return@runCatching false
        dis.readInt()
        val iv = ByteArray(GCM_IV_LENGTH)
        dis.readFully(iv)
        val isFinal = dis.readByte().toInt() == 1
        val cipherLen = dis.readInt()
        val cipherBytes = ByteArray(cipherLen)
        dis.readFully(cipherBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(buildChunkAad(0L, isFinal))
        cipher.doFinal(cipherBytes)
        true
      }
    }.getOrDefault(false)
  }

  fun decryptFileToBytes(file: File): ByteArray {
    if (!isEncryptedFile(file)) {
      return file.readBytes()
    }
    val baos = ByteArrayOutputStream(file.length().toInt().coerceAtLeast(256))
    FileInputStream(file).use { decryptStream(it, baos) }
    return baos.toByteArray()
  }

  fun decryptFileToFile(encryptedOrLegacyFile: File, destPlainFile: File) {
    if (!isEncryptedFile(encryptedOrLegacyFile)) {
      encryptedOrLegacyFile.copyTo(destPlainFile, overwrite = true)
      return
    }
    FileInputStream(encryptedOrLegacyFile).use { input ->
      FileOutputStream(destPlainFile).use { output ->
        decryptStream(input, output)
        output.fd.sync()
      }
    }
  }

  fun encryptString(plain: String): String {
    if (plain.isEmpty()) return ""
    if (plain.startsWith(STRING_PREFIX)) return plain
    val key = keyProvider.getOrCreateKey()
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    val combined = ByteArray(iv.size + encrypted.size)
    System.arraycopy(iv, 0, combined, 0, iv.size)
    System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
    return STRING_PREFIX + Base64.getEncoder().encodeToString(combined)
  }

  fun decryptString(stored: String?): String? {
    if (stored == null) return null
    if (stored.isEmpty()) return ""
    if (!stored.startsWith(STRING_PREFIX)) {
      // Legacy unencrypted text prior to migration
      return stored
    }
    return runCatching {
      val payload = Base64.getDecoder().decode(stored.removePrefix(STRING_PREFIX))
      if (payload.size <= GCM_IV_LENGTH) return@runCatching ""
      val iv = payload.copyOfRange(0, GCM_IV_LENGTH)
      val cipherText = payload.copyOfRange(GCM_IV_LENGTH, payload.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, keyProvider.getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }.getOrDefault("")
  }

  fun isEncryptedString(stored: String?): Boolean {
    return !stored.isNullOrEmpty() && stored.startsWith(STRING_PREFIX)
  }

  private fun writeEncryptedChunk(
    dos: DataOutputStream,
    key: SecretKey,
    plainChunk: ByteArray,
    chunkIndex: Long,
    isFinal: Boolean,
  ) {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    require(iv.size == GCM_IV_LENGTH) { "Unexpected GCM IV length: ${iv.size}" }
    cipher.updateAAD(buildChunkAad(chunkIndex, isFinal))
    val encrypted = cipher.doFinal(plainChunk)

    dos.write(iv)
    dos.writeByte(if (isFinal) 1 else 0)
    dos.writeInt(encrypted.size)
    dos.write(encrypted)
  }

  private fun buildChunkAad(chunkIndex: Long, isFinal: Boolean): ByteArray {
    return ByteBuffer.allocate(9)
      .putLong(chunkIndex)
      .put(if (isFinal) 1.toByte() else 0.toByte())
      .array()
  }

  private fun readFullChunk(input: InputStream, dest: ByteArray): Int {
    var total = 0
    while (total < dest.size) {
      val read = input.read(dest, total, dest.size - total)
      if (read < 0) break
      total += read
    }
    return total
  }

  companion object {
    private val MAGIC_BYTES = byteArrayOf('D'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())
    private const val CHUNK_SIZE = 64 * 1024
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val STRING_PREFIX = "enc:v1:"
  }
}
