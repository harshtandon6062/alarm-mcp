package com.harshtandon.alarmmcp.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.R

/** Addresses for the About section. A blank one is left out, as this build has no page for it. */
data class AboutLinks(
  val privacy: String,
  val terms: String,
  val help: String,
  val report: String,
)

/**
 * Settings. [onAssistants] and [onConnectionInstructions] are null when this build has no
 * assistant service, as connecting is then impossible.
 */
@Composable
fun SettingsList(
  appearance: Appearance,
  onAppearance: (Appearance) -> Unit,
  version: String,
  links: AboutLinks,
  onOpenLink: (String) -> Unit,
  onPermissions: () -> Unit,
  onAssistants: (() -> Unit)?,
  onConnectionInstructions: (() -> Unit)?,
  onBack: () -> Unit,
) {
  Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
    Text(
      stringResource(R.string.settings),
      style = MaterialTheme.typography.headlineSmall,
      modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
    )
    if (onAssistants != null) {
      Section(R.string.settings_assistants)
      SettingRow(stringResource(R.string.connected_assistants), onClick = onAssistants)
    }
    Section(R.string.appearance)
    Column(modifier = Modifier.selectableGroup()) {
      for ((choice, label) in
        listOf(
          Appearance.System to R.string.appearance_system,
          Appearance.Light to R.string.appearance_light,
          Appearance.Dark to R.string.appearance_dark,
        )) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .selectable(
                selected = appearance == choice,
                role = Role.RadioButton,
                onClick = { onAppearance(choice) },
              )
              .padding(horizontal = 24.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          // The whole row is the control, so the button itself takes no clicks.
          RadioButton(selected = appearance == choice, onClick = null)
          Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
        }
      }
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    SettingRow(
      stringResource(R.string.permissions),
      supporting = stringResource(R.string.permissions_detail),
      onClick = onPermissions,
    )
    Section(R.string.about)
    ListItem(headlineContent = { Text(stringResource(R.string.version, version)) })
    if (onConnectionInstructions != null) {
      SettingRow(stringResource(R.string.connection_instructions), onClick = onConnectionInstructions)
    }
    for ((label, address) in
      listOf(
        R.string.privacy_policy to links.privacy,
        R.string.terms_of_use to links.terms,
        R.string.help to links.help,
        R.string.report_problem to links.report,
      )) {
      if (address.isNotBlank()) SettingRow(stringResource(label)) { onOpenLink(address) }
    }
    TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 16.dp)) {
      Text(stringResource(R.string.back))
    }
  }
}

@Composable
private fun Section(title: Int) {
  Text(
    stringResource(title),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier =
      Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp)
        .semantics { heading() },
  )
}

@Composable
private fun SettingRow(headline: String, supporting: String? = null, onClick: () -> Unit) {
  ListItem(
    headlineContent = { Text(headline) },
    supportingContent = supporting?.let { { Text(it) } },
    modifier = Modifier.clickable(onClick = onClick),
  )
}
