package com.harshtandon.alarmmcp.ringing

/**
 * Stops what a ringing alarm plays. The vibration ends first: releasing the sound can take more
 * than 100 ms after ten minutes of ringing, and a phone that has gone quiet must not still vibrate.
 */
internal fun endAlarmOutputs(stopVibration: () -> Unit, stopSound: () -> Unit) {
  stopVibration()
  stopSound()
}
