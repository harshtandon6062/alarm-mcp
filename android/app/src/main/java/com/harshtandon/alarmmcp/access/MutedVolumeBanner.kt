package com.harshtandon.alarmmcp.access

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.R

/** Shown above the alarm list while the alarm volume is muted, as Google Clock does (#104). */
@Composable
internal fun MutedVolumeBanner(onUnmute: () -> Unit) {
  Card(
    modifier = Modifier.fillMaxWidth().padding(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(stringResource(R.string.alarm_volume_muted))
      val label = stringResource(R.string.unmute_alarm_volume_description)
      Button(
        onClick = onUnmute,
        modifier = Modifier.padding(top = 8.dp).semantics { contentDescription = label },
      ) {
        Text(stringResource(R.string.unmute_alarm_volume))
      }
    }
  }
}
