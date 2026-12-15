package com.docvault.app.ui.viewer

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.docvault.app.AppContainer
import com.docvault.app.data.VaultSettings
import com.docvault.app.sync.DriveSyncWorker
import com.docvault.app.security.SecureClipboardHelper
import com.docvault.app.ui.components.EditDocumentDialog
import com.docvault.app.ui.components.SmartShareSheet
import com.docvault.app.ui.components.TagPill
import com.docvault.app.util.PrintAndShareHelper
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DocumentViewerScreen(
  docId: String,
  container: AppContainer,
  activity: FragmentActivity,
  onBack: () -> Unit,
) {
  val documents by container.repository.documents.collectAsState()
  val allTags by container.repository.tags.collectAsState()
  val settings by container.preferences.settingsFlow.collectAsState(initial = VaultSettings())
  val doc = documents.firstOrNull { it.id == docId }

  val scope = rememberCoroutineScope()

  var highBrightness by remember { mutableStateOf(false) }
  var trimMargins by remember { mutableStateOf(true) }
  var showEditDialog by remember { mutableStateOf(false) }
  var showSmartShareSheet by remember { mutableStateOf(false) }
  var revealNumber by remember { mutableStateOf(false) }

  var scale by remember { mutableFloatStateOf(1f) }
  var offset by remember { mutableStateOf(Offset.Zero) }
  var viewerSize by remember { mutableStateOf(IntSize.Zero) }

  var pdfPageIndex by remember { mutableIntStateOf(0) }
  var pdfPageCount by remember { mutableIntStateOf(1) }
  var pdfBitmap by remember { mutableStateOf<Bitmap?>(null) }
  var pdfLoading by remember { mutableStateOf(false) }

  // Restore original screen brightness on exit
  DisposableEffect(highBrightness) {
    val lp = activity.window.attributes
    lp.screenBrightness = if (highBrightness) 1.0f else -1.0f
    activity.window.attributes = lp
    onDispose {
      val restore = activity.window.attributes
      restore.screenBrightness = -1.0f
      activity.window.attributes = restore
    }
  }

  var localFile by remember(doc?.localPath) { mutableStateOf<File?>(null) }
  var decryptingFile by remember(doc?.localPath) { mutableStateOf(doc?.localPath != null) }

  LaunchedEffect(doc?.localPath) {
    localFile?.delete()
    localFile = null
    decryptingFile = doc?.localPath != null
    val session = container.fileStorage.openDecryptedSessionFile(doc?.localPath, doc?.id ?: "viewer")
    localFile = session
    decryptingFile = false
  }

  LaunchedEffect(localFile, doc?.isPdf, pdfPageIndex, trimMargins) {
    val activeFile = localFile
    if (doc != null && doc.isPdf && activeFile != null) {
      pdfLoading = true
      val count = runCatching { container.fileStorage.getPdfPageCount(activeFile) }.getOrDefault(1)
      pdfPageCount = count.coerceAtLeast(1)
      val clamped = pdfPageIndex.coerceIn(0, pdfPageCount - 1)
      if (clamped != pdfPageIndex) pdfPageIndex = clamped
      val bmp =
        container.fileStorage.renderPdfPage(
          pdfFile = activeFile,
          pageIndex = clamped,
          targetWidthPx = 2048,
          trimMargins = trimMargins,
        )
      pdfBitmap?.recycle()
      pdfBitmap = bmp
      pdfLoading = false
    }
  }

  DisposableEffect(doc?.localPath) {
    onDispose {
      localFile?.delete()
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      localFile?.delete()
      pdfBitmap?.recycle()
      pdfBitmap = null
    }
  }

  if (doc == null) {
    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text("Document") },
          navigationIcon = {
            IconButton(onClick = onBack) {
              Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
          },
        )
      },
    ) { innerPadding ->
      Box(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentAlignment = Alignment.Center,
      ) {
        Text("Document not found")
      }
    }
    return
  }

  val transformState =
    rememberTransformableState { zoomChange, panChange, _ ->
      val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
      scale = nextScale
      if (nextScale <= 1.02f) {
        offset = Offset.Zero
      } else {
        val maxX = (viewerSize.width * (nextScale - 1f)) / 2f
        val maxY = (viewerSize.height * (nextScale - 1f)) / 2f
        val raw = offset + panChange
        offset =
          Offset(
            x = if (maxX > 0f) raw.x.coerceIn(-maxX, maxX) else raw.x,
            y = if (maxY > 0f) raw.y.coerceIn(-maxY, maxY) else raw.y,
          )
      }
    }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = doc.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
          }
        },
        actions = {
          if (doc.isPdf) {
            IconButton(
              onClick = {
                scale = 1f
                offset = Offset.Zero
                trimMargins = !trimMargins
                Toast.makeText(
                  activity,
                  if (trimMargins) "Auto-trimming white margins" else "Showing full PDF page",
                  Toast.LENGTH_SHORT,
                ).show()
              },
            ) {
              Icon(
                imageVector = Icons.Rounded.CropFree,
                contentDescription = "Toggle trim white borders",
                tint =
                  if (trimMargins) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurface,
              )
            }
          }
          IconButton(onClick = { highBrightness = !highBrightness }) {
            Icon(
              imageVector =
                if (highBrightness) Icons.Rounded.BrightnessHigh
                else Icons.Rounded.BrightnessLow,
              contentDescription = "Boost screen brightness for scanning",
              tint =
                if (highBrightness) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
            )
          }
          IconButton(
            onClick = {
              scope.launch {
                container.repository.toggleFavorite(doc.id)
                if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
                  DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
                }
              }
            },
          ) {
            Icon(
              imageVector = if (doc.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
              contentDescription = "Pin document",
              tint =
                if (doc.isFavorite) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
            )
          }
          IconButton(onClick = { showEditDialog = true }) {
            Icon(Icons.Rounded.Edit, contentDescription = "Edit tags and details")
          }
        },
      )
    },
    bottomBar = {
      BottomAppBar {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          FilledTonalButton(
            onClick = {
              scope.launch {
                container.lockManager.suppressNextBackgroundLock()
                PrintAndShareHelper.printDocument(activity, doc, container.fileStorage)
              }
            },
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Rounded.Print, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Print")
          }
          Button(
            onClick = { showSmartShareSheet = true },
            modifier = Modifier.weight(1f),
          ) {
            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Share")
          }
          OutlinedButton(
            onClick = { showEditDialog = true },
          ) {
            Text("Tags")
          }
        }
      }
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
    ) {
      if (doc.tags.isNotEmpty() || !doc.docNumber.isNullOrBlank() || doc.notes.isNotBlank()) {
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.secondaryContainer,
              ) {
                Text(
                  text = doc.category.displayName,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
              }
              doc.tags.forEach { tag -> TagPill(tag = tag) }
            }
            if (!doc.docNumber.isNullOrBlank()) {
              val displayedNumber =
                if (doc.isSensitive && !revealNumber) {
                  val raw = doc.docNumber
                  if (raw.length <= 4) "••••" else "•".repeat(raw.length - 4) + raw.takeLast(4)
                } else {
                  doc.docNumber
                }
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  text = displayedNumber,
                  style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                  modifier = Modifier.weight(1f),
                )
                if (doc.isSensitive) {
                  IconButton(
                    onClick = { revealNumber = !revealNumber },
                    modifier = Modifier.size(32.dp),
                  ) {
                    Icon(
                      imageVector =
                        if (revealNumber) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                      contentDescription = "Toggle number visibility",
                      modifier = Modifier.size(18.dp),
                    )
                  }
                }
                IconButton(
                  onClick = {
                    SecureClipboardHelper.copy(
                      context = activity,
                      label = "Document ID",
                      value = doc.docNumber,
                      isSensitive = doc.isSensitive,
                    )
                    val msg =
                      if (doc.isSensitive) "Copied ID number (auto-clears in 45s)"
                      else "Copied ID number"
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                  },
                  modifier = Modifier.size(32.dp),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy number",
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
            if (doc.notes.isNotBlank()) {
              Text(
                text = doc.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }

      Box(
        modifier =
          Modifier
            .weight(1f)
            .fillMaxWidth()
            .onSizeChanged { viewerSize = it }
            .background(Color(0xFF141619))
            .pointerInput(Unit) {
              detectTapGestures(
                onDoubleTap = {
                  if (scale > 1.2f) {
                    scale = 1f
                    offset = Offset.Zero
                  } else {
                    scale = 2.4f
                  }
                },
              )
            }
            .transformable(state = transformState),
        contentAlignment = Alignment.Center,
      ) {
        if (decryptingFile) {
          CircularProgressIndicator(color = Color.White)
        } else if (localFile == null) {
          Text(
            text = "Offline file missing. Sync from Google Drive to restore.",
            color = Color.White,
            modifier = Modifier.padding(24.dp),
          )
        } else if (doc.isPdf) {
          if (pdfLoading) {
            CircularProgressIndicator(color = Color.White)
          } else {
            val bmp = pdfBitmap
            if (bmp != null && !bmp.isRecycled) {
              Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "${doc.title} page ${pdfPageIndex + 1}",
                contentScale = ContentScale.Fit,
                modifier =
                  Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                      scaleX = scale,
                      scaleY = scale,
                      translationX = offset.x,
                      translationY = offset.y,
                    ),
              )
            } else {
              Text("Unable to render PDF page", color = Color.White)
            }
          }

          if (pdfPageCount > 1) {
            Surface(
              shape = RoundedCornerShape(24.dp),
              color = Color.Black.copy(alpha = 0.72f),
              modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
              ) {
                IconButton(
                  enabled = pdfPageIndex > 0,
                  onClick = {
                    scale = 1f
                    offset = Offset.Zero
                    pdfPageIndex--
                  },
                ) {
                  Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "Previous page",
                    tint = Color.White,
                  )
                }
                Text(
                  text = "Page ${pdfPageIndex + 1} / $pdfPageCount",
                  color = Color.White,
                  style = MaterialTheme.typography.labelLarge,
                )
                IconButton(
                  enabled = pdfPageIndex < pdfPageCount - 1,
                  onClick = {
                    scale = 1f
                    offset = Offset.Zero
                    pdfPageIndex++
                  },
                ) {
                  Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "Next page",
                    tint = Color.White,
                  )
                }
              }
            }
          }
        } else {
          AsyncImage(
            model = localFile,
            contentDescription = doc.title,
            contentScale = ContentScale.Fit,
            modifier =
              Modifier
                .fillMaxSize()
                .graphicsLayer(
                  scaleX = scale,
                  scaleY = scale,
                  translationX = offset.x,
                  translationY = offset.y,
                ),
          )
        }

        if (highBrightness) {
          Surface(
            color = Color.Black.copy(alpha = 0.65f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
          ) {
            Text(
              text = "Max brightness on for easy scanning",
              color = Color.White,
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
          }
        }
      }
    }
  }

  if (showSmartShareSheet) {
    SmartShareSheet(
      doc = doc,
      currentPdfPageIndex = pdfPageIndex,
      container = container,
      activity = activity,
      onDismiss = { showSmartShareSheet = false },
    )
  }

  if (showEditDialog) {
    EditDocumentDialog(
      initialTitle = doc.title,
      initialCategory = doc.category,
      initialTagIds = doc.tags.map { it.id }.toSet(),
      initialDocNumber = doc.docNumber.orEmpty(),
      initialNotes = doc.notes,
      initialFavorite = doc.isFavorite,
      initialSensitive = doc.isSensitive,
      extractedText = doc.extractedText,
      allTags = allTags,
      isNewDocument = false,
      onCreateTag = { name -> container.repository.createOrGetTag(name) },
      onDismiss = { showEditDialog = false },
      onSave = { title, category, tagIds, docNumber, notes, isFavorite, isSensitive ->
        scope.launch {
          container.repository.updateDocumentMetadata(
            docId = doc.id,
            title = title,
            category = category,
            tagIds = tagIds,
            docNumber = docNumber,
            notes = notes,
            isFavorite = isFavorite,
            isSensitive = isSensitive,
          )
          showEditDialog = false
          if (settings.autoSyncEnabled && !settings.driveFolderId.isNullOrBlank()) {
            DriveSyncWorker.enqueueImmediateSync(activity, settings.wifiOnlySync)
          }
        }
      },
    )
  }
}
