package com.docvault.app.ui.profile

import com.docvault.app.security.SecureClipboardHelper
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.docvault.app.AppContainer
import com.docvault.app.profile.ProfileCategory
import com.docvault.app.profile.ProfileFieldItem
import com.docvault.app.profile.ProfileVerificationStatus
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
  container: AppContainer,
  activity: FragmentActivity,
  onOpenVault: () -> Unit,
  onOpenTools: () -> Unit,
  onOpenDocument: (String) -> Unit,
  onOpenSettings: () -> Unit,
) {
  val fields by container.profileRepository.fields.collectAsState()
  val documents by container.repository.documents.collectAsState()
  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  var searchQuery by remember { mutableStateOf("") }
  var selectedCategory by remember { mutableStateOf<ProfileCategory?>(null) }
  var revealedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  var editingField by remember { mutableStateOf<ProfileFieldItem?>(null) }
  var showAddFieldDialog by remember { mutableStateOf(false) }

  fun copyText(label: String, text: String, isSensitive: Boolean = true) {
    SecureClipboardHelper.copy(activity, label, text, isSensitive = isSensitive)
  }

  val fullName = remember(fields) { fields.firstOrNull { it.fieldKey == "full_name" }?.value }
  val dob = remember(fields) { fields.firstOrNull { it.fieldKey == "dob" }?.value }
  val nationality = remember(fields) { fields.firstOrNull { it.fieldKey == "nationality" }?.value }
  val gender = remember(fields) { fields.firstOrNull { it.fieldKey == "gender" }?.value }

  val quickIdKeys = remember { setOf("pan_number", "aadhaar_number", "passport_number") }
  val quickShortcuts =
    remember(fields) {
      fields.filter { it.isPinned || it.fieldKey in quickIdKeys }.take(4)
    }

  val filteredFields =
    remember(fields, searchQuery, selectedCategory) {
      val q = searchQuery.trim().lowercase()
      fields.filter { item ->
        if (selectedCategory != null && item.category != selectedCategory) return@filter false
        if (q.isEmpty()) return@filter true
        item.label.lowercase().contains(q) ||
          item.value.lowercase().contains(q) ||
          item.category.displayName.lowercase().contains(q) ||
          (item.sourceDocTitle?.lowercase()?.contains(q) == true)
      }
    }

  val groupedFields =
    remember(filteredFields) {
      ProfileCategory.entries.mapNotNull { cat ->
        val catFields = filteredFields.filter { it.category == cat }
        if (catFields.isEmpty()) null else cat to catFields
      }
    }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Profile", fontWeight = FontWeight.SemiBold)
            Text(
              text = "${fields.size} credentials • Tap any row to copy",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        actions = {
          IconButton(
            onClick = {
              scope.launch {
                container.profileRepository.rebuildFromDocuments(documents)
                snackbarHostState.showSnackbar("Refreshed from ${documents.size} document(s)")
              }
            },
          ) {
            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh from documents")
          }
          IconButton(
            enabled = filteredFields.isNotEmpty(),
            onClick = {
              val summary = filteredFields.joinToString("\n") { "${it.label}: ${it.value}" }
              copyText(selectedCategory?.displayName ?: "Profile Summary", summary)
            },
          ) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy all visible")
          }
          IconButton(onClick = onOpenSettings) {
            Icon(Icons.Rounded.Settings, contentDescription = "Settings")
          }
        },
      )
    },
    floatingActionButton = {
      ExtendedFloatingActionButton(
        onClick = { showAddFieldDialog = true },
        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
        text = { Text("Add Field") },
      )
    },
    bottomBar = {
      NavigationBar {
        NavigationBarItem(
          selected = false,
          onClick = onOpenVault,
          icon = { Icon(Icons.Rounded.Folder, contentDescription = null) },
          label = { Text("Vault") },
        )
        NavigationBarItem(
          selected = true,
          onClick = {},
          icon = { Icon(Icons.Rounded.Person, contentDescription = null) },
          label = { Text("Profile") },
        )
        NavigationBarItem(
          selected = false,
          onClick = onOpenTools,
          icon = { Icon(Icons.Rounded.Build, contentDescription = null) },
          label = { Text("Tools") },
        )
      }
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
    ) {
      // Compact search pill
      Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .height(42.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (searchQuery.isEmpty()) {
              Text(
                text = "Search credentials…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            BasicTextField(
              value = searchQuery,
              onValueChange = { searchQuery = it },
              singleLine = true,
              textStyle =
                MaterialTheme.typography.bodyMedium.copy(
                  color = MaterialTheme.colorScheme.onSurface,
                ),
              cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
              modifier = Modifier.fillMaxWidth(),
            )
          }
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(32.dp)) {
              Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
            }
          }
        }
      }

      // Single compact Category filter strip
      LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item {
          FilterChip(
            selected = selectedCategory == null,
            onClick = { selectedCategory = null },
            label = { Text("All (${fields.size})") },
          )
        }
        items(ProfileCategory.entries, key = { it.name }) { cat ->
          val count = fields.count { it.category == cat }
          if (count > 0 || selectedCategory == cat) {
            FilterChip(
              selected = selectedCategory == cat,
              onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
              label = { Text("${cat.displayName} ($count)") },
            )
          }
        }
      }

      if (fields.isEmpty()) {
        Column(
          modifier = Modifier.fillMaxSize().padding(32.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Badge,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp),
          )
          Spacer(modifier = Modifier.height(14.dp))
          Text("No Profile Credentials Yet", style = MaterialTheme.typography.titleMedium)
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            "Add your Passport, PAN, Aadhaar, or academic PDFs in Vault and DocVault will build your 1-tap copy profile automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      } else if (groupedFields.isEmpty()) {
        Column(
          modifier = Modifier.fillMaxSize().padding(32.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
          )
          Spacer(modifier = Modifier.height(12.dp))
          Text("No Matching Credentials", style = MaterialTheme.typography.titleMedium)
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            "Try a different search term or clear your category filter.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
          if (searchQuery.isNotEmpty() || selectedCategory != null) {
            Spacer(modifier = Modifier.height(12.dp))
            TextButton(
              onClick = {
                searchQuery = ""
                selectedCategory = null
              },
            ) {
              Text("Clear filters")
            }
          }
        }
      } else {
        LazyColumn(
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          // Unified Digital Identity Hero Card
          if (!fullName.isNullOrBlank() && selectedCategory == null && searchQuery.isBlank()) {
            item(key = "hero_identity_card") {
              Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(modifier = Modifier.padding(16.dp)) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    val initials =
                      fullName
                        .split(Regex("\\s+"))
                        .filter { it.isNotBlank() }
                        .take(2)
                        .joinToString("") { it.first().uppercaseChar().toString() }
                        .ifBlank { "ID" }
                    Box(
                      modifier =
                        Modifier
                          .size(48.dp)
                          .clip(CircleShape)
                          .background(MaterialTheme.colorScheme.primary),
                      contentAlignment = Alignment.Center,
                    ) {
                      Text(
                        text = initials,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                      )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = fullName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                      )
                      val metaSummary =
                        listOfNotNull(dob, gender, nationality).joinToString(" • ")
                      if (metaSummary.isNotBlank()) {
                        Text(
                          text = metaSummary,
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        )
                      }
                    }
                    IconButton(onClick = { copyText("Full Name", fullName, isSensitive = false) }) {
                      Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy Full Name",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                      )
                    }
                  }

                  if (quickShortcuts.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                      verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                      quickShortcuts.forEach { quick ->
                        val shortLabel =
                          when (quick.fieldKey) {
                            "pan_number" -> "PAN"
                            "aadhaar_number" -> "Aadhaar"
                            "passport_number" -> "Passport"
                            else -> quick.label
                          }
                        AssistChip(
                          onClick = { copyText(quick.label, quick.value, isSensitive = quick.isSensitive) },
                          label = {
                            Text(
                              "Copy $shortLabel",
                              style = MaterialTheme.typography.labelSmall,
                            )
                          },
                          leadingIcon = {
                            Icon(
                              Icons.Rounded.ContentCopy,
                              contentDescription = null,
                              modifier = Modifier.size(14.dp),
                            )
                          },
                        )
                      }
                    }
                  }
                }
              }
            }
          }

          // One clean grouped Surface card per Category
          items(groupedFields, key = { it.first.name }) { (category, catFields) ->
            GroupedProfileSection(
              category = category,
              fields = catFields,
              revealedIds = revealedIds,
              onToggleReveal = { id ->
                revealedIds = if (id in revealedIds) revealedIds - id else revealedIds + id
              },
              onCopyField = { field -> copyText(field.label, field.value, isSensitive = field.isSensitive) },
              onCopyCategory = {
                val block = catFields.joinToString("\n") { "${it.label}: ${it.value}" }
                copyText(category.displayName, block)
              },
              onTogglePin = { id ->
                scope.launch { container.profileRepository.togglePinned(id) }
              },
              onEditField = { field -> editingField = field },
              onOpenSourceDoc = { docId -> onOpenDocument(docId) },
            )
          }
        }
      }
    }
  }

  if (showAddFieldDialog || editingField != null) {
    val target = editingField
    EditProfileFieldDialog(
      existing = target,
      onDismiss = {
        showAddFieldDialog = false
        editingField = null
      },
      onSave = { label, value, category, isSensitive, isPinned ->
        scope.launch {
          container.profileRepository.upsertCustomOrEditedField(
            existingId = target?.id,
            label = label,
            value = value,
            category = category,
            isSensitive = isSensitive,
            isPinned = isPinned,
          )
          showAddFieldDialog = false
          editingField = null
        }
      },
      onDelete =
        if (target != null) {
          {
            scope.launch {
              container.profileRepository.deleteField(target.id)
              editingField = null
            }
          }
        } else {
          null
        },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupedProfileSection(
  category: ProfileCategory,
  fields: List<ProfileFieldItem>,
  revealedIds: Set<String>,
  onToggleReveal: (String) -> Unit,
  onCopyField: (ProfileFieldItem) -> Unit,
  onCopyCategory: () -> Unit,
  onTogglePin: (String) -> Unit,
  onEditField: (ProfileFieldItem) -> Unit,
  onOpenSourceDoc: (String) -> Unit,
) {
  Column {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = category.displayName,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
      )
      TextButton(
        onClick = onCopyCategory,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        modifier = Modifier.height(28.dp),
      ) {
        Icon(
          Icons.Rounded.ContentCopy,
          contentDescription = null,
          modifier = Modifier.size(13.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text("Copy all", style = MaterialTheme.typography.labelSmall)
      }
    }

    Spacer(modifier = Modifier.height(4.dp))

    Surface(
      shape = RoundedCornerShape(20.dp),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column {
        fields.forEachIndexed { index, field ->
          val isRevealed = field.id in revealedIds
          val displayValue =
            if (field.isSensitive && !isRevealed) maskCredential(field.value) else field.value
          var menuExpanded by remember { mutableStateOf(false) }

          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .combinedClickable(
                  onClick = { onCopyField(field) },
                  onLongClick = { menuExpanded = true },
                )
                .padding(start = 16.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                if (field.isPinned) {
                  Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = "Pinned",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 4.dp).size(12.dp),
                  )
                }
                Text(
                  text = field.label,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (field.verificationStatus != ProfileVerificationStatus.UNVERIFIED) {
                  Spacer(modifier = Modifier.width(4.dp))
                  Icon(
                    imageVector = Icons.Rounded.Verified,
                    contentDescription = "Verified",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(12.dp),
                  )
                }
              }
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = displayValue,
                style =
                  if (field.category == ProfileCategory.GOVERNMENT_IDS) {
                    MaterialTheme.typography.bodyLarge.copy(
                      fontFamily = FontFamily.Monospace,
                      fontWeight = FontWeight.Medium,
                    )
                  } else {
                    MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                  },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              val sourceLine =
                when {
                  field.verificationStatus == ProfileVerificationStatus.USER_CONFIRMED ->
                    field.verificationDetail ?: "Confirmed by you"
                  !field.sourceDocTitle.isNullOrBlank() && field.verificationStatus == ProfileVerificationStatus.VERIFIED ->
                    "Verified from ${field.sourceDocTitle}"
                  !field.sourceDocTitle.isNullOrBlank() ->
                    "Check source: ${field.sourceDocTitle}"
                  else -> null
                }
              if (sourceLine != null) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                  text = sourceLine,
                  style = MaterialTheme.typography.labelSmall,
                  color =
                    if (field.verificationStatus == ProfileVerificationStatus.UNVERIFIED) {
                      MaterialTheme.colorScheme.tertiary
                    } else {
                      MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    },
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }

            if (field.isSensitive) {
              IconButton(
                onClick = { onToggleReveal(field.id) },
                modifier = Modifier.size(34.dp),
              ) {
                Icon(
                  imageVector =
                    if (isRevealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                  contentDescription = "Reveal or hide",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
            }

            IconButton(
              onClick = { onCopyField(field) },
              modifier = Modifier.size(34.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "Copy ${field.label}",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
            }

            Box {
              IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(32.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.MoreVert,
                  contentDescription = "Options for ${field.label}",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
              DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
              ) {
                DropdownMenuItem(
                  text = { Text("Edit") },
                  leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                  onClick = {
                    menuExpanded = false
                    onEditField(field)
                  },
                )
                DropdownMenuItem(
                  text = { Text(if (field.isPinned) "Unpin" else "Pin to Quick Copy") },
                  leadingIcon = {
                    Icon(
                      if (field.isPinned) Icons.Rounded.StarOutline else Icons.Rounded.Star,
                      contentDescription = null,
                    )
                  },
                  onClick = {
                    menuExpanded = false
                    onTogglePin(field.id)
                  },
                )
                if (!field.sourceDocId.isNullOrBlank()) {
                  DropdownMenuItem(
                    text = { Text("Open ${field.sourceDocTitle ?: "Source Doc"}") },
                    leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null) },
                    onClick = {
                      menuExpanded = false
                      onOpenSourceDoc(field.sourceDocId)
                    },
                  )
                }
              }
            }
          }

          if (index < fields.lastIndex) {
            HorizontalDivider(
              modifier = Modifier.padding(horizontal = 16.dp),
              thickness = 0.5.dp,
              color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )
          }
        }
      }
    }
  }
}

private fun maskCredential(raw: String): String {
  val trimmed = raw.trim()
  if (trimmed.length <= 4) return "••••"
  return "•".repeat((trimmed.length - 4).coerceAtMost(8)) + trimmed.takeLast(4)
}

@Composable
private fun EditProfileFieldDialog(
  existing: ProfileFieldItem?,
  onDismiss: () -> Unit,
  onSave: (
    label: String,
    value: String,
    category: ProfileCategory,
    isSensitive: Boolean,
    isPinned: Boolean,
  ) -> Unit,
  onDelete: (() -> Unit)?,
) {
  var label by remember { mutableStateOf(existing?.label.orEmpty()) }
  var value by remember { mutableStateOf(existing?.value.orEmpty()) }
  var category by remember { mutableStateOf(existing?.category ?: ProfileCategory.PERSONAL) }
  var isSensitive by remember { mutableStateOf(existing?.isSensitive ?: false) }
  var isPinned by remember { mutableStateOf(existing?.isPinned ?: false) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (existing == null) "Add Profile Credential" else "Edit Credential") },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          label = { Text("Label (e.g. Blood Group, UPI ID)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = value,
          onValueChange = { value = it },
          label = { Text("Value") },
          maxLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )
        Text("Category", style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(ProfileCategory.entries, key = { it.name }) { cat ->
            FilterChip(
              selected = category == cat,
              onClick = { category = cat },
              label = { Text(cat.displayName) },
            )
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Mask value until revealed", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = isSensitive, onCheckedChange = { isSensitive = it })
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Pin to Quick Copy", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = isPinned, onCheckedChange = { isPinned = it })
        }
      }
    },
    confirmButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (onDelete != null) {
          IconButton(onClick = onDelete) {
            Icon(Icons.Rounded.Delete, contentDescription = "Delete field", tint = MaterialTheme.colorScheme.error)
          }
        }
        Button(
          enabled = label.isNotBlank() && value.isNotBlank(),
          onClick = { onSave(label, value, category, isSensitive, isPinned) },
        ) {
          Text("Save")
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
