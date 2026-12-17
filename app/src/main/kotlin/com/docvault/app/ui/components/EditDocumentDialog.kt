package com.docvault.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.docvault.app.data.DocCategory
import com.docvault.app.data.DocumentClassifier
import com.docvault.app.data.TagItem
import kotlinx.coroutines.launch

private val QUICK_DOC_TITLES =
  listOf("PAN Card", "Aadhaar Card", "Passport", "Driving License", "Voter ID", "Health Insurance")

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EditDocumentDialog(
  initialTitle: String,
  initialCategory: DocCategory,
  initialTagIds: Set<String>,
  initialDocNumber: String,
  initialNotes: String,
  initialFavorite: Boolean,
  initialSensitive: Boolean,
  extractedText: String = "",
  allTags: List<TagItem>,
  isNewDocument: Boolean,
  onCreateTag: suspend (String) -> TagItem,
  onDismiss: () -> Unit,
  onSave: (
    title: String,
    category: DocCategory,
    tagIds: List<String>,
    docNumber: String?,
    notes: String,
    isFavorite: Boolean,
    isSensitive: Boolean,
  ) -> Unit,
) {
  var title by remember { mutableStateOf(initialTitle) }
  var selectedCategory by remember { mutableStateOf(initialCategory) }
  var selectedTagIds by remember { mutableStateOf(initialTagIds) }
  var docNumber by remember { mutableStateOf(initialDocNumber) }
  var notes by remember { mutableStateOf(initialNotes) }
  var isFavorite by remember { mutableStateOf(initialFavorite) }
  var isSensitive by remember { mutableStateOf(initialSensitive) }
  var newTagText by remember { mutableStateOf("") }
  val scope = rememberCoroutineScope()

  val liveSuggestion =
    remember(title, extractedText, notes) {
      DocumentClassifier.classify(title = title, extractedText = extractedText, notes = notes)
    }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (isNewDocument) "Save Document" else "Edit Document") },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Document Name") },
          placeholder = { Text("e.g. PAN Card, Aadhaar Card") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )

        if (isNewDocument) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            QUICK_DOC_TITLES.forEach { preset ->
              AssistChip(
                onClick = { title = preset },
                label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
              )
            }
          }
        }

        if (liveSuggestion.category != DocCategory.OTHER || liveSuggestion.suggestedTags.isNotEmpty()) {
          OutlinedButton(
            onClick = {
              scope.launch {
                if (liveSuggestion.category != DocCategory.OTHER) {
                  selectedCategory = liveSuggestion.category
                }
                val newIds = selectedTagIds.toMutableSet()
                for (name in liveSuggestion.suggestedTags) {
                  newIds += onCreateTag(name).id
                }
                selectedTagIds = newIds
                if (docNumber.isBlank() && !liveSuggestion.extractedDocNumber.isNullOrBlank()) {
                  docNumber = liveSuggestion.extractedDocNumber
                }
                if (liveSuggestion.isLikelySensitive) {
                  isSensitive = true
                }
              }
            },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            val preview =
              buildList {
                if (liveSuggestion.category != DocCategory.OTHER) add(liveSuggestion.category.displayName)
                addAll(liveSuggestion.suggestedTags.take(3))
              }.joinToString(" • ")
            Text("Auto-apply: $preview", maxLines = 1)
          }
        }

        Text("Category", style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(DocCategory.entries, key = { it.name }) { cat ->
            FilterChip(
              selected = selectedCategory == cat,
              onClick = { selectedCategory = cat },
              label = { Text(cat.displayName) },
            )
          }
        }

        Text("Tags", style = MaterialTheme.typography.titleSmall)
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          allTags.forEach { tag ->
            val selected = tag.id in selectedTagIds
            FilterChip(
              selected = selected,
              onClick = {
                selectedTagIds =
                  if (selected) selectedTagIds - tag.id else selectedTagIds + tag.id
              },
              label = { Text(tag.name) },
              leadingIcon =
                if (selected) {
                  { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else {
                  null
                },
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = newTagText,
            onValueChange = { newTagText = it },
            label = { Text("Create new tag") },
            placeholder = { Text("e.g. KYC, Visa") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          Spacer(modifier = Modifier.width(6.dp))
          IconButton(
            enabled = newTagText.isNotBlank(),
            onClick = {
              val candidate = newTagText.trim()
              if (candidate.isNotBlank()) {
                scope.launch {
                  val created = onCreateTag(candidate)
                  selectedTagIds = selectedTagIds + created.id
                  newTagText = ""
                }
              }
            },
          ) {
            Icon(Icons.Rounded.Add, contentDescription = "Add tag")
          }
        }

        OutlinedTextField(
          value = docNumber,
          onValueChange = { docNumber = it },
          label = { Text("ID / Reference Number (Optional)") },
          placeholder = { Text("For quick copy when filling forms") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
          value = notes,
          onValueChange = { notes = it },
          label = { Text("Notes (Optional)") },
          placeholder = { Text("Expiry date, holder name, etc.") },
          maxLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Pin to Quick Access", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Shows at the top for 1-tap opening",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(checked = isFavorite, onCheckedChange = { isFavorite = it })
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Mask ID Number", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Hides digits until you tap reveal",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(checked = isSensitive, onCheckedChange = { isSensitive = it })
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSave(
            title.trim().ifBlank { "Document" },
            selectedCategory,
            selectedTagIds.toList(),
            docNumber.trim().takeIf { it.isNotBlank() },
            notes.trim(),
            isFavorite,
            isSensitive,
          )
        },
      ) {
        Text("Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel")
      }
    },
  )
}

@Composable
fun BatchTagDialog(
  selectedCount: Int,
  allTags: List<TagItem>,
  onCreateTag: suspend (String) -> TagItem,
  onDismiss: () -> Unit,
  onPickTag: (TagItem) -> Unit,
) {
  var newTagText by remember { mutableStateOf("") }
  val scope = rememberCoroutineScope()

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add Tag to $selectedCount Document(s)") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          allTags.forEach { tag ->
            AssistChip(
              onClick = { onPickTag(tag) },
              label = { Text(tag.name) },
            )
          }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
            value = newTagText,
            onValueChange = { newTagText = it },
            label = { Text("Or create tag") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          IconButton(
            enabled = newTagText.isNotBlank(),
            onClick = {
              val candidate = newTagText.trim()
              if (candidate.isNotBlank()) {
                scope.launch {
                  val tag = onCreateTag(candidate)
                  onPickTag(tag)
                }
              }
            },
          ) {
            Icon(Icons.Rounded.Add, contentDescription = "Create and apply tag")
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("Close") }
    },
  )
}

@Composable
fun ManageTagsDialog(
  allTags: List<TagItem>,
  docCountByTagId: Map<String, Int>,
  onCreateTag: suspend (String) -> TagItem,
  onDeleteCustomTag: suspend (String) -> Unit,
  onReclassifyAll: suspend () -> Unit,
  onDismiss: () -> Unit,
) {
  var newTagText by remember { mutableStateOf("") }
  var reclassifying by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()

  AlertDialog(
    onDismissRequest = { if (!reclassifying) onDismiss() },
    properties = DialogProperties(dismissOnBackPress = !reclassifying, dismissOnClickOutside = !reclassifying),
    title = { Text("Manage Tags") },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedButton(
          enabled = !reclassifying,
          onClick = {
            reclassifying = true
            scope.launch {
              try {
                onReclassifyAll()
                onDismiss()
              } finally {
                reclassifying = false
              }
            }
          },
          modifier = Modifier.fillMaxWidth(),
        ) {
          if (reclassifying) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Analyzing & Auto-Tagging…")
          } else {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Smart Auto-Tag All Documents")
          }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
            value = newTagText,
            onValueChange = { newTagText = it },
            label = { Text("New custom tag") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          Spacer(modifier = Modifier.width(6.dp))
          IconButton(
            enabled = newTagText.isNotBlank(),
            onClick = {
              val candidate = newTagText.trim()
              if (candidate.isNotBlank()) {
                scope.launch {
                  onCreateTag(candidate)
                  newTagText = ""
                }
              }
            },
          ) {
            Icon(Icons.Rounded.Add, contentDescription = "Add tag")
          }
        }

        allTags.forEach { tag ->
          val count = docCountByTagId[tag.id] ?: 0
          ListItem(
            headlineContent = { Text(tag.name) },
            supportingContent = {
              Text(
                if (tag.isPreset) "Built-in • $count doc(s)" else "Custom • $count doc(s)",
                style = MaterialTheme.typography.labelSmall,
              )
            },
            trailingContent = {
              if (!tag.isPreset) {
                IconButton(onClick = { scope.launch { onDeleteCustomTag(tag.id) } }) {
                  Icon(Icons.Rounded.Delete, contentDescription = "Delete ${tag.name}")
                }
              }
            },
          )
        }
      }
    },
    confirmButton = {
      TextButton(enabled = !reclassifying, onClick = onDismiss) { Text("Done") }
    },
  )
}
