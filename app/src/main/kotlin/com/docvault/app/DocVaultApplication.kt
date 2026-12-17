package com.docvault.app

import android.app.Application
import com.docvault.app.data.DocumentRepository
import com.docvault.app.data.LocalFileStorage
import com.docvault.app.data.VaultDatabaseHelper
import com.docvault.app.data.VaultPreferences
import com.docvault.app.profile.ProfileRepository
import com.docvault.app.security.AndroidKeyStoreKeyProvider
import com.docvault.app.security.AppLockManager
import com.docvault.app.security.EnvelopeMasterKeyProvider
import com.docvault.app.security.VaultCryptoManager
import com.docvault.app.sync.DriveSyncEngine
import com.docvault.app.sync.DriveSyncWorker
import com.docvault.app.sync.GoogleDriveApiClient
import com.docvault.app.sync.GoogleDriveAuthManager
import com.docvault.app.tools.DocumentToolsEngine
import com.docvault.app.tools.PhoneScanSummary
import com.docvault.app.update.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
  private val useStrongBox = AndroidKeyStoreKeyProvider.hasStrongBox(application.packageManager)
  private val kekProvider =
    AndroidKeyStoreKeyProvider(
      keyAlias = "docvault_kek_v2",
      preferStrongBox = useStrongBox,
    )
  private val legacyDirectProvider =
    AndroidKeyStoreKeyProvider(
      keyAlias = "docvault_master_key_v1",
      preferStrongBox = useStrongBox,
    )
  val keyProvider = EnvelopeMasterKeyProvider(application.filesDir, kekProvider)
  val crypto = VaultCryptoManager(keyProvider, legacyKeyProvider = legacyDirectProvider)
  val dbHelper = VaultDatabaseHelper(application)
  val fileStorage = LocalFileStorage(application, crypto)
  val repository = DocumentRepository(dbHelper, fileStorage, crypto)
  val profileRepository = ProfileRepository(dbHelper, crypto)
  val preferences = VaultPreferences(application)
  val lockManager = AppLockManager(onLocked = { fileStorage.clearSensitiveTempCaches() })
  val authManager = GoogleDriveAuthManager(application)
  val driveClient = GoogleDriveApiClient()
  val syncEngine = DriveSyncEngine(repository, preferences, authManager, driveClient)
  val toolsEngine = DocumentToolsEngine(application)
  val updateManager = AppUpdateManager(application)
  @Volatile var cachedPhoneScanSummary: PhoneScanSummary? = null
}

class DocVaultApplication : Application() {
  lateinit var container: AppContainer
    private set

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    appScope.launch {
      // Wipe any leftover ephemeral decrypted files before running startup migration/refresh
      container.fileStorage.clearDecryptedSessionCache()
      container.updateManager.clearOldUpdateApks()
      container.fileStorage.migratePlaintextFilesToEncrypted()
      container.repository.encryptLegacyPlaintextDatabaseRows()
      container.profileRepository.encryptLegacyRows()
      container.repository.refresh()
      container.profileRepository.refresh()
      val settings = container.preferences.getCurrent()
      if (settings.classifierVersion < CURRENT_CLASSIFIER_VERSION) {
        runCatching {
          container.repository.reclassifyAllDocuments(
            overwriteExistingTags = settings.classifierVersion < 2,
            forceReOcr = settings.classifierVersion < CURRENT_CLASSIFIER_VERSION,
          )
          container.preferences.setClassifierVersion(CURRENT_CLASSIFIER_VERSION)
        }
      }
      container.profileRepository.rebuildFromDocuments(container.repository.documents.value)
      container.lockManager.initialize(settings.appLockEnabled)
      DriveSyncWorker.schedulePeriodicSync(
        context = this@DocVaultApplication,
        enabled = settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank(),
        wifiOnly = settings.wifiOnlySync,
      )
      container.repository.documents.collect { docs ->
        container.profileRepository.rebuildFromDocuments(docs)
      }
    }
  }

  companion object {
    private const val CURRENT_CLASSIFIER_VERSION = 5
  }
}
