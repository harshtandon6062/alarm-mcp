plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

android {
  namespace = "com.harshtandon.alarmmcp"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.harshtandon.alarmmcp"
    minSdk = 26
    targetSdk = 36
    versionCode = 1
    versionName = "0.1.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    // Each test starts from a fresh install state with no saved or scheduled alarms.
    testInstrumentationRunnerArguments["clearPackageData"] = "true"
    // About links in Settings, as -PprivacyUrl=https://… and so on. Settings leaves out any not set.
    for ((field, property) in
      listOf(
        "PRIVACY_URL" to "privacyUrl",
        "TERMS_URL" to "termsUrl",
        "HELP_URL" to "helpUrl",
        "REPORT_URL" to "reportUrl",
      )) {
      val address = providers.gradleProperty(property).getOrElse("")
      require(address.isEmpty() || Regex("https://[^\\s\"\\\\]+").matches(address)) {
        "$property must be an https address"
      }
      buildConfigField("String", field, "\"$address\"")
    }
  }

  buildTypes {
    debug {
      // `npm run dev` in worker/, reached through `adb reverse tcp:8787 tcp:8787`.
      buildConfigField("String", "WORKER_ORIGIN", "\"http://127.0.0.1:8787\"")
    }
    release {
      // Pass -PworkerOrigin=https://… once a Worker is hosted. Pairing stays hidden without it.
      val workerOrigin = providers.gradleProperty("workerOrigin").getOrElse("")
      // Release traffic carries pairing codes and tokens, so only HTTPS, and only an origin (#27).
      require(workerOrigin.isEmpty() || Regex("https://[A-Za-z0-9.-]+(:[0-9]+)?").matches(workerOrigin)) {
        "workerOrigin must be an https origin without a path or trailing slash"
      }
      buildConfigField("String", "WORKER_ORIGIN", "\"$workerOrigin\"")
      isMinifyEnabled = false
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }
  testOptions {
    execution = "ANDROIDX_TEST_ORCHESTRATOR"
  }
  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  testImplementation(libs.junit)
  testImplementation(libs.json)
  implementation("com.google.firebase:firebase-messaging:24.1.2")
  implementation("androidx.work:work-runtime:2.10.1")
  constraints {
    implementation("androidx.fragment:fragment:1.3.0") {
      because("Play services under Firebase brings in 1.1.0, which breaks activity result requests")
    }
  }
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  debugImplementation(libs.androidx.compose.ui.tooling)

  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  // Android's accessibility checks in Compose tests (#25).
  androidTestImplementation(libs.androidx.compose.ui.test.junit4.accessibility)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.rules)
  androidTestImplementation(libs.androidx.test.uiautomator)
  androidTestUtil(libs.androidx.test.orchestrator)
  androidTestUtil(libs.androidx.test.services)
}
