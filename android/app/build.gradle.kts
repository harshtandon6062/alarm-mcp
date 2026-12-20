plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

/**
 * Stops a release build before it compiles when a live value is missing or not https (#118).
 * Without them the release quietly hides pairing (workerOrigin), never registers for push
 * (firebase.xml) or leaves out the Settings links (the four page addresses).
 * -PallowMissingReleaseValues=true turns the failure into a warning, for local test builds only.
 */
abstract class CheckReleaseValues : DefaultTask() {
  @get:Input abstract val values: MapProperty<String, String>
  @get:Input abstract val firebaseStrings: ListProperty<String>
  @get:Internal abstract val firebase: RegularFileProperty
  @get:Input abstract val allowMissing: Property<Boolean>

  @TaskAction
  fun check() {
    val problems = mutableListOf<String>()
    for ((name, value) in values.get()) {
      when {
        value.isEmpty() -> problems += "-P$name is missing"
        !value.startsWith("https://") -> problems += "-P$name must be an https address"
      }
    }
    val file = firebase.get().asFile
    if (!file.isFile) {
      problems += "firebase.xml is missing (expected at ${file.path})"
    } else {
      val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
      val strings = factory.newDocumentBuilder().parse(file).getElementsByTagName("string")
      val found = (0 until strings.length).associate { index ->
        val element = strings.item(index) as org.w3c.dom.Element
        element.getAttribute("name") to element.textContent.trim()
      }
      for (name in firebaseStrings.get()) {
        if (found[name].isNullOrEmpty()) problems += "firebase.xml has no value for $name"
      }
    }
    if (problems.isEmpty()) return
    val message = buildString {
      appendLine("This release build lacks live values, so it would ship without pairing, push or Settings links:")
      problems.forEach { appendLine("  - $it") }
      append("See docs/release/signing-and-upload.md. For a local test build only, pass -PallowMissingReleaseValues=true.")
    }
    if (allowMissing.get()) logger.warn("Warning: $message") else throw GradleException(message)
  }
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
    // About links in Settings, as -PprivacyUrl=https://… and so on. Settings leaves out any not
    // set, which only debug and explicitly incomplete release builds allow (checkReleaseValues).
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
      // -PworkerOrigin=https://… for the hosted Worker. Pairing stays hidden without it, which
      // only an explicitly incomplete release build allows (checkReleaseValues).
      val workerOrigin = providers.gradleProperty("workerOrigin").getOrElse("")
      // Release traffic carries pairing codes and tokens, so only HTTPS, and only an origin (#27).
      require(workerOrigin.isEmpty() || Regex("https://[A-Za-z0-9.-]+(:[0-9]+)?").matches(workerOrigin)) {
        "workerOrigin must be an https origin without a path or trailing slash"
      }
      buildConfigField("String", "WORKER_ORIGIN", "\"$workerOrigin\"")
      // Unshrunk on purpose: R8 would need its own emulator run on a release build to show
      // that alarms, WorkManager and Firebase still work (#114).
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

val checkReleaseValues =
  tasks.register<CheckReleaseValues>("checkReleaseValues") {
    description = "Fails a release build that lacks its Worker origin, page addresses or Firebase values."
    for (name in listOf("workerOrigin", "privacyUrl", "termsUrl", "helpUrl", "reportUrl")) {
      values.put(name, providers.gradleProperty(name).orElse(""))
    }
    firebaseStrings.set(listOf("google_app_id", "google_api_key", "gcm_defaultSenderId", "project_id"))
    firebase.set(layout.projectDirectory.file("src/release/res/values/firebase.xml"))
    allowMissing.set(providers.gradleProperty("allowMissingReleaseValues").map { it.toBoolean() }.orElse(false))
  }

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseValues) }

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
