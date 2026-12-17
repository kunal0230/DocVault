package com.docvault.app.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed

@Composable
fun LockScreen(
  onUnlockRequested: (onError: (String) -> Unit) -> Unit,
) {
  var errorText by remember { mutableStateOf<String?>(null) }
  val lifecycleOwner = LocalLifecycleOwner.current

  LaunchedEffect(lifecycleOwner) {
    lifecycleOwner.lifecycle.withResumed {
      onUnlockRequested { msg -> errorText = msg }
    }
  }

  Scaffold { innerPadding ->
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .padding(32.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(88.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Lock,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.padding(22.dp),
        )
      }
      Spacer(modifier = Modifier.height(24.dp))
      Text(
        text = "DocVault is Locked",
        style = MaterialTheme.typography.headlineSmall,
      )
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = "Unlock with your Pixel fingerprint, face, or device PIN to access your documents.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      if (!errorText.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(16.dp))
        Text(
          text = errorText!!,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          textAlign = TextAlign.Center,
        )
      }
      Spacer(modifier = Modifier.height(28.dp))
      Button(
        onClick = {
          errorText = null
          onUnlockRequested { msg -> errorText = msg }
        },
      ) {
        Icon(
          imageVector = Icons.Rounded.Fingerprint,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text("Unlock DocVault")
      }
    }
  }
}
