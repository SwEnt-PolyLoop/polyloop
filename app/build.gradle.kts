// Edited with Claude.

import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.androidApplication)
  alias(libs.plugins.kotlinCompose)
  alias(libs.plugins.ktfmt)
  alias(libs.plugins.sonar)
  alias(libs.plugins.googleServices)
  id("jacoco")
}

// The Maps SDK key, read from MAPS_API_KEY in local.properties or else in the environment (the
// Build APK workflow), so it stays out of git (see the README). Without it, e.g. on CI, the app
// still builds and the maps show no tiles. The fallback is a placeholder rather than a blank value,
// because the Maps SDK throws when it finds no key. An unset GitHub secret arrives as blank.
val mapsApiKey: String =
    Properties()
        .apply { rootProject.file("local.properties").takeIf { it.isFile }?.reader()?.use(::load) }
        .getProperty("MAPS_API_KEY")
        ?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable("MAPS_API_KEY").orNull?.takeIf { it.isNotBlank() }
        ?: "MAPS_API_KEY_NOT_SET"

android {
  namespace = "com.swent.polyloop"
  compileSdk = 37

  defaultConfig {
    applicationId = "com.swent.polyloop"
    minSdk = 28
    targetSdk = 34
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    manifestPlaceholders["mapsApiKey"] = mapsApiKey
    vectorDrawables { useSupportLibrary = true }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
          getDefaultProguardFile("proguard-android-optimize.txt"),
          "proguard-rules.pro",
      )
    }

    debug {
      enableUnitTestCoverage = true
      enableAndroidTestCoverage = true
    }
  }

  testCoverage { jacocoVersion = "0.8.11" }

  buildFeatures { compose = true }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      isReturnDefaultValues = true
    }
  }

  // Robolectric needs to be run only in debug. But its tests are placed in the shared source set
  // (test)
  // The next lines transfers the src/test/* from shared to the testDebug one
  //
  // This prevent errors from occurring during unit tests
  sourceSets.getByName("testDebug") {
    val test = sourceSets.getByName("test")

    java.directories.clear()
    java.directories.addAll(test.java.directories)
    res.directories.clear()
    res.directories.addAll(test.res.directories)
    resources.directories.clear()
    resources.directories.addAll(test.resources.directories)
  }

  sourceSets.getByName("test") {
    java.directories.clear()
    res.directories.clear()
    resources.directories.clear()
  }
}

// With AGP 9+ the JVM target is set outside the Android block.
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

sonar {
  properties {
    property("sonar.projectKey", "SwEnt-PolyLoop_polyloop")
    property("sonar.projectName", "polyloop")
    property("sonar.organization", "swent-polyloop")
    property("sonar.host.url", "https://sonarcloud.io")
    // Comma-separated paths to the various directories containing the *.xml JUnit report files.
    // Each path may be absolute or relative to the project base directory.
    property(
        "sonar.junit.reportPaths",
        "${project.layout.buildDirectory.get()}/test-results/testDebugUnitTest/",
    )
    // Paths to xml files with Android Lint issues. If the main flavor is changed, this file will
    // have to be changed too.
    property(
        "sonar.androidLint.reportPaths",
        "${project.layout.buildDirectory.get()}/reports/lint-results-debug.xml",
    )
    // Paths to JaCoCo XML coverage report files.
    property(
        "sonar.coverage.jacoco.xmlReportPaths",
        "${project.layout.buildDirectory.get()}/reports/jacoco/jacocoTestReport/jacocoTestReport.xml",
    )
  }
}

// Kaspresso pulls in protobuf-lite 3.0.1 (through espresso-contrib's accessibility framework),
// which clashes with Firestore's protobuf-javalite and crashes Firestore in instrumented tests.
configurations
    .matching { it.name.contains("AndroidTest") }
    .configureEach { exclude(group = "com.google.protobuf", module = "protobuf-lite") }

// When a library is used both by robolectric and connected tests, use this function
fun DependencyHandlerScope.globalTestImplementation(dep: Any) {
  androidTestImplementation(dep)
  testImplementation(dep)
}

dependencies {
  val composeBom = platform(libs.compose.bom)

  // ----------       App       ------------
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.appcompat)
  implementation(libs.material)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  // Jetpack Compose
  implementation(composeBom)
  implementation(libs.compose.ui)
  implementation(libs.compose.ui.graphics)
  // Material Design 3
  implementation(libs.compose.material3)
  implementation(libs.compose.material.icons)
  // Icons outside the core set, such as Balance on Dispute; R8 strips the unused ones
  implementation(libs.compose.material.icons.extended)
  // Integration with activities
  implementation(libs.compose.activity)
  // Integration with ViewModels
  implementation(libs.compose.viewmodel)
  // Navigation between screens
  implementation(libs.compose.navigation)
  // Loading images from a URL (listing photos), with the https loader
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)
  // In-app camera for listing photos (no gallery, no system camera)
  implementation(libs.camera.core)
  implementation(libs.camera.camera2)
  implementation(libs.camera.lifecycle)
  implementation(libs.camera.view)
  // Handover QR code: ZXing draws it, the ML Kit code scanner (Google Play services) reads it,
  // without the camera permission
  implementation(libs.zxing.core)
  implementation(libs.code.scanner)
  // Google Maps SDK for Android, through its Compose wrapper (pickup area on Listing detail)
  implementation(libs.maps.compose)
  // Local upload queue: sends handover photos taken offline once the phone is online, even after
  // the app was closed or the phone restarted
  implementation(libs.work.runtime)
  // Android Studio Preview support
  implementation(libs.compose.preview)
  // Firebase
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.auth)
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.storage)
  implementation(libs.firebase.functions)
  // Lets us call .await() on Firebase Tasks inside coroutines
  implementation(libs.kotlinx.coroutines.play.services)

  // ----------    Debug only     ------------
  debugImplementation(libs.compose.tooling)
  debugImplementation(libs.compose.test.manifest)

  // ----------  Unit tests only  ------------
  testImplementation(libs.junit)
  testImplementation(libs.mockk)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)

  // ---- Unit and instrumented tests (Robolectric + connected) ----
  globalTestImplementation(composeBom)
  globalTestImplementation(libs.androidx.junit)
  globalTestImplementation(libs.androidx.espresso.core)
  // UI Tests
  globalTestImplementation(libs.compose.test.junit)
  // Kaspresso test framework
  globalTestImplementation(libs.kaspresso)
  globalTestImplementation(libs.kaspresso.compose)
  // Runs the upload queue's jobs at once in tests, without waiting for a network
  globalTestImplementation(libs.work.testing)
}

tasks.withType<Test> {
  // Configure Jacoco for each tests
  configure<JacocoTaskExtension> {
    isIncludeNoLocationClasses = true
    excludes = listOf("jdk.internal.*")
  }
}

tasks.register("jacocoTestReport", JacocoReport::class) {
  group = "verification"
  description = "Builds the Jacoco coverage report of the unit and instrumented tests for Sonar."
  mustRunAfter("testDebugUnitTest", "connectedDebugAndroidTest")

  reports {
    xml.required = true
    html.required = true
  }

  val fileFilter =
      listOf(
          "**/R.class",
          "**/R$*.class",
          "**/BuildConfig.*",
          "**/Manifest*.*",
          "**/*Test*.*",
          "android/**/*.*",
      )

  val debugTree =
      fileTree(
          "${project.layout.buildDirectory.get()}/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes"
      ) {
        exclude(fileFilter)
      }

  val mainSrc = "${project.layout.projectDirectory}/src/main/java"
  sourceDirectories.setFrom(files(mainSrc))
  classDirectories.setFrom(files(debugTree))
  executionData.setFrom(
      fileTree(project.layout.buildDirectory.get()) {
        include("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec")
        include("outputs/code_coverage/debugAndroidTest/connected/*/coverage.ec")
      }
  )
}
