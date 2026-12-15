plugins {
  alias(libs.plugins.android.test)
}

// Tests in their own process. Android kills the app when someone withdraws exact alarm access,
// which would also end a test running inside the app.
android {
  namespace = "com.harshtandon.alarmmcp.devicetest"
  compileSdk = 36
  targetProjectPath = ":app"
  experimentalProperties["android.experimental.self-instrumenting"] = true
  defaultConfig {
    minSdk = 26
    targetSdk = 36
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin {
  jvmToolchain(17)
}

androidComponents {
  beforeVariants(selector().withBuildType("release")) { it.enable = false }
}

dependencies {
  implementation(libs.androidx.test.ext.junit)
  implementation(libs.androidx.test.runner)
  implementation(libs.androidx.test.uiautomator)
}
