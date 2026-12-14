package com.docvault.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object VaultHome : NavKey

@Serializable data object ProfileRoute : NavKey

@Serializable data object ToolsRoute : NavKey

@Serializable data class DocumentViewer(val docId: String) : NavKey

@Serializable data object SettingsRoute : NavKey
