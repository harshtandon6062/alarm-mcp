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
import androidx.compose.ui.unit.dp
import com.harshtandon.alarmmcp.R

/** Shown above the alarm list only while Android stops alarms from ringing. */
@Composable
internal fun BlockedBanner(onAllowExactAlarms: () -> Unit) {
  Card(
    modifier = Modifier.fillMaxWidth().padding(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(stringResource(R.string.alarms_blocked))
      Button(onClick = onAllowExactAlarms, modifier = Modifier.padding(top = 8.dp)) {
        Text(stringResource(R.string.allow_exact_alarms))
      }
    }
  }
}
