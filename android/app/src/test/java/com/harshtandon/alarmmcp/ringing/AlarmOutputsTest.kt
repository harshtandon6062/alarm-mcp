package com.harshtandon.alarmmcp.ringing

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order in which a ringing alarm goes quiet. */
class AlarmOutputsTest {
  @Test
  fun theVibrationEndsBeforeTheSoundSoTheSilentPhoneNeverStillVibrates() {
    val ended = mutableListOf<String>()

    endAlarmOutputs(stopVibration = { ended += "vibration" }, stopSound = { ended += "sound" })

    assertEquals(listOf("vibration", "sound"), ended)
  }
}
