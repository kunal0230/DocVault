package com.docvault.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class DocVaultTab {
  VAULT,
  PROFILE,
  TOOLS,
}

@Composable
fun vaultCardBorder(selected: Boolean = false): BorderStroke =
  BorderStroke(
    width = if (selected) 1.5.dp else 0.75.dp,
    color =
      if (selected) MaterialTheme.colorScheme.primary
      else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f),
  )

@Composable
fun DocVaultBottomBar(
  selectedTab: DocVaultTab,
  onOpenVault: () -> Unit,
  onOpenProfile: () -> Unit,
  onOpenTools: () -> Unit,
) {
  Column {
    HorizontalDivider(
      thickness = 0.5.dp,
      color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
    NavigationBar(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
      tonalElevation = 0.dp,
    ) {
      NavigationBarItem(
        selected = selectedTab == DocVaultTab.VAULT,
        onClick = { if (selectedTab != DocVaultTab.VAULT) onOpenVault() },
        icon = { Icon(Icons.Rounded.Folder, contentDescription = null) },
        label = {
          Text(
            "Vault",
            fontWeight =
              if (selectedTab == DocVaultTab.VAULT) FontWeight.SemiBold else FontWeight.Medium,
          )
        },
      )
      NavigationBarItem(
        selected = selectedTab == DocVaultTab.PROFILE,
        onClick = { if (selectedTab != DocVaultTab.PROFILE) onOpenProfile() },
        icon = { Icon(Icons.Rounded.Person, contentDescription = null) },
        label = {
          Text(
            "Profile",
            fontWeight =
              if (selectedTab == DocVaultTab.PROFILE) FontWeight.SemiBold else FontWeight.Medium,
          )
        },
      )
      NavigationBarItem(
        selected = selectedTab == DocVaultTab.TOOLS,
        onClick = { if (selectedTab != DocVaultTab.TOOLS) onOpenTools() },
        icon = { Icon(Icons.Rounded.Build, contentDescription = null) },
        label = {
          Text(
            "Tools",
            fontWeight =
              if (selectedTab == DocVaultTab.TOOLS) FontWeight.SemiBold else FontWeight.Medium,
          )
        },
      )
    }
  }
}

@Composable
fun VaultSearchPill(
  query: String,
  onQueryChange: (String) -> Unit,
  placeholder: String,
  modifier: Modifier = Modifier,
  trailingContent: @Composable (RowScope.() -> Unit)? = null,
) {
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    modifier =
      modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .height(44.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxSize().padding(start = 14.dp, end = 6.dp),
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
        if (query.isEmpty()) {
          Text(
            text = placeholder,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        BasicTextField(
          value = query,
          onValueChange = onQueryChange,
          singleLine = true,
          textStyle =
            MaterialTheme.typography.bodyMedium.copy(
              color = MaterialTheme.colorScheme.onSurface,
            ),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          modifier = Modifier.fillMaxWidth(),
        )
      }
      if (query.isNotEmpty()) {
        IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(34.dp)) {
          Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
        }
      }
      if (trailingContent != null) {
        trailingContent()
      }
    }
  }
}

@Composable
fun SheetOptionRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  highlighted: Boolean = false,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color =
      if (highlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
      else MaterialTheme.colorScheme.surfaceContainerLow,
    border = vaultCardBorder(),
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(12.dp),
        color =
          if (highlighted) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.size(42.dp),
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint =
            if (highlighted) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.padding(10.dp),
        )
      }
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.size(20.dp),
      )
    }
  }
}
