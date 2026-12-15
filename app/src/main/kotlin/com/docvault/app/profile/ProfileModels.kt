package com.docvault.app.profile

import kotlinx.serialization.Serializable

enum class ProfileCategory(val displayName: String, val sortOrder: Int) {
  PERSONAL("Personal Details", 0),
  GOVERNMENT_IDS("Government IDs", 1),
  EDUCATION("Education & Scores", 2),
  CONTACT_FINANCE("Contact & Other", 3);

  companion object {
    fun fromStorage(value: String?): ProfileCategory {
      return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: CONTACT_FINANCE
    }
  }
}

@Serializable
data class ProfileFieldItem(
  val id: String,
  val fieldKey: String,
  val label: String,
  val value: String,
  val category: ProfileCategory,
  val sourceDocId: String? = null,
  val sourceDocTitle: String? = null,
  val isSensitive: Boolean = false,
  val isPinned: Boolean = false,
  val isUserEdited: Boolean = false,
  val updatedAtMs: Long = 0L,
)
