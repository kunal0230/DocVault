package com.docvault.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "docvault_prefs")

data class VaultSettings(
  val appLockEnabled: Boolean = true,
  val lockTimeoutSeconds: Int = 0,
  val screenPrivacyEnabled: Boolean = true,
  val driveFolderId: String? = null,
  val driveFolderName: String? = null,
  val googleAccountEmail: String? = null,
  val autoSyncEnabled: Boolean = true,
  val wifiOnlySync: Boolean = false,
  val lastSyncAtMs: Long? = null,
  val lastSyncSummary: String? = null,
  val lastSyncError: String? = null,
  val viewAsGrid: Boolean = false,
  val classifierVersion: Int = 0,
  val updateRepoSlug: String = VaultPreferences.DEFAULT_UPDATE_REPO,
  val encryptedGithubToken: String? = null,
)

class VaultPreferences(private val context: Context) {

  val settingsFlow: Flow<VaultSettings> =
    context.vaultDataStore.data.map { prefs ->
      VaultSettings(
        appLockEnabled = prefs[KEY_APP_LOCK_ENABLED] ?: true,
        lockTimeoutSeconds = prefs[KEY_LOCK_TIMEOUT_SECONDS] ?: 0,
        screenPrivacyEnabled = prefs[KEY_SCREEN_PRIVACY_ENABLED] ?: true,
        driveFolderId = prefs[KEY_DRIVE_FOLDER_ID],
        driveFolderName = prefs[KEY_DRIVE_FOLDER_NAME],
        googleAccountEmail = prefs[KEY_GOOGLE_ACCOUNT_EMAIL],
        autoSyncEnabled = prefs[KEY_AUTO_SYNC_ENABLED] ?: true,
        wifiOnlySync = prefs[KEY_WIFI_ONLY_SYNC] ?: false,
        lastSyncAtMs = prefs[KEY_LAST_SYNC_AT_MS],
        lastSyncSummary = prefs[KEY_LAST_SYNC_SUMMARY],
        lastSyncError = prefs[KEY_LAST_SYNC_ERROR],
        viewAsGrid = prefs[KEY_VIEW_AS_GRID] ?: false,
        classifierVersion = prefs[KEY_CLASSIFIER_VERSION] ?: 0,
        updateRepoSlug = prefs[KEY_UPDATE_REPO_SLUG]?.ifBlank { DEFAULT_UPDATE_REPO } ?: DEFAULT_UPDATE_REPO,
        encryptedGithubToken = prefs[KEY_UPDATE_GITHUB_TOKEN],
      )
    }

  suspend fun getCurrent(): VaultSettings = settingsFlow.first()

  suspend fun setAppLockEnabled(enabled: Boolean) {
    context.vaultDataStore.edit { it[KEY_APP_LOCK_ENABLED] = enabled }
  }

  suspend fun setLockTimeoutSeconds(seconds: Int) {
    context.vaultDataStore.edit { it[KEY_LOCK_TIMEOUT_SECONDS] = seconds }
  }

  suspend fun setScreenPrivacyEnabled(enabled: Boolean) {
    context.vaultDataStore.edit { it[KEY_SCREEN_PRIVACY_ENABLED] = enabled }
  }

  suspend fun setViewAsGrid(asGrid: Boolean) {
    context.vaultDataStore.edit { it[KEY_VIEW_AS_GRID] = asGrid }
  }

  suspend fun setClassifierVersion(version: Int) {
    context.vaultDataStore.edit { it[KEY_CLASSIFIER_VERSION] = version }
  }

  suspend fun setGoogleAccountEmail(email: String?) {
    context.vaultDataStore.edit {
      if (email == null) it.remove(KEY_GOOGLE_ACCOUNT_EMAIL) else it[KEY_GOOGLE_ACCOUNT_EMAIL] = email
    }
  }

  suspend fun setDriveFolder(folderId: String?, folderName: String?) {
    context.vaultDataStore.edit {
      if (folderId == null) it.remove(KEY_DRIVE_FOLDER_ID) else it[KEY_DRIVE_FOLDER_ID] = folderId
      if (folderName == null) it.remove(KEY_DRIVE_FOLDER_NAME) else it[KEY_DRIVE_FOLDER_NAME] = folderName
    }
  }

  suspend fun setAutoSyncEnabled(enabled: Boolean) {
    context.vaultDataStore.edit { it[KEY_AUTO_SYNC_ENABLED] = enabled }
  }

  suspend fun setWifiOnlySync(wifiOnly: Boolean) {
    context.vaultDataStore.edit { it[KEY_WIFI_ONLY_SYNC] = wifiOnly }
  }

  suspend fun recordSyncResult(timestampMs: Long, summary: String?, error: String?) {
    context.vaultDataStore.edit {
      it[KEY_LAST_SYNC_AT_MS] = timestampMs
      if (summary == null) it.remove(KEY_LAST_SYNC_SUMMARY) else it[KEY_LAST_SYNC_SUMMARY] = summary
      if (error == null) it.remove(KEY_LAST_SYNC_ERROR) else it[KEY_LAST_SYNC_ERROR] = error
    }
  }

  suspend fun setUpdateSource(repoSlug: String, encryptedToken: String?) {
    val normalized = repoSlug.trim().removePrefix("https://github.com/").trim('/').ifBlank { DEFAULT_UPDATE_REPO }
    context.vaultDataStore.edit {
      it[KEY_UPDATE_REPO_SLUG] = normalized
      if (encryptedToken.isNullOrBlank()) it.remove(KEY_UPDATE_GITHUB_TOKEN)
      else it[KEY_UPDATE_GITHUB_TOKEN] = encryptedToken
    }
  }

  suspend fun clearGoogleDriveConnection() {
    context.vaultDataStore.edit {
      it.remove(KEY_DRIVE_FOLDER_ID)
      it.remove(KEY_DRIVE_FOLDER_NAME)
      it.remove(KEY_GOOGLE_ACCOUNT_EMAIL)
      it.remove(KEY_LAST_SYNC_SUMMARY)
      it.remove(KEY_LAST_SYNC_ERROR)
    }
  }

  companion object {
    private val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
    private val KEY_LOCK_TIMEOUT_SECONDS = intPreferencesKey("lock_timeout_seconds")
    private val KEY_SCREEN_PRIVACY_ENABLED = booleanPreferencesKey("screen_privacy_enabled")
    private val KEY_DRIVE_FOLDER_ID = stringPreferencesKey("drive_folder_id")
    private val KEY_DRIVE_FOLDER_NAME = stringPreferencesKey("drive_folder_name")
    private val KEY_GOOGLE_ACCOUNT_EMAIL = stringPreferencesKey("google_account_email")
    private val KEY_AUTO_SYNC_ENABLED = booleanPreferencesKey("auto_sync_enabled")
    private val KEY_WIFI_ONLY_SYNC = booleanPreferencesKey("wifi_only_sync")
    private val KEY_LAST_SYNC_AT_MS = longPreferencesKey("last_sync_at_ms")
    private val KEY_LAST_SYNC_SUMMARY = stringPreferencesKey("last_sync_summary")
    private val KEY_LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")
    private val KEY_VIEW_AS_GRID = booleanPreferencesKey("view_as_grid")
    private val KEY_CLASSIFIER_VERSION = intPreferencesKey("classifier_version")
    private val KEY_UPDATE_REPO_SLUG = stringPreferencesKey("update_repo_slug")
    private val KEY_UPDATE_GITHUB_TOKEN = stringPreferencesKey("update_github_token")
    const val DEFAULT_UPDATE_REPO = "kunal0230/DocVault"
  }
}
