package com.harshtandon.alarmmcp.ringing

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoundDiagnosticsTest {
  @Test
  fun failedSoundSourcesAllowFallbackWithoutLoggingPrivateDetails() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val details = "PrivateLabel26 /music/PrivateChime26.ogg"
    // Android can silently replace an invalid system ringtone. Fail at source opening instead.
    assertNull(RingingService.play(context, "Default sound") { throw IOException(details) })
    assertNull(RingingService.play(context, "Default sound") { throw SecurityException(details) })

    val warnings = TestPhone(context).shell("logcat -d --pid=${Process.myPid()} -s RingingService:W")
    assertTrue("Missing I/O diagnostic", warnings.contains("Default sound is unavailable"))
    assertTrue("Missing permission diagnostic", warnings.contains("Default sound is not readable"))
    assertFalse("Sound filename leaked", warnings.contains("PrivateChime26"))
    assertFalse("Alarm label leaked", warnings.contains("PrivateLabel26"))
  }
}
