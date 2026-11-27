import java.util.Properties
plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
}
// Release signing: path from env CAJITARD_SIGNING (or -Pcajitard.signing=...), default ../.secrets/cajitard-release.properties.
// The file holds storeFile/storePassword/keyAlias/keyPassword and is NEVER committed or zipped.
val releaseProps = Properties().apply {
  val f = file(System.getenv("CAJITARD_SIGNING") ?: (findProperty("cajitard.signing") as String?) ?: "${rootDir}/../.secrets/cajitard-release.properties")
  if (f.isFile) f.inputStream().use { load(it) }
}
android {
  namespace = "com.listo.pos"
  compileSdk = 35
  defaultConfig {
    applicationId = "com.listo.pos"
    minSdk = 26
    targetSdk = 35
    versionCode = 36
    versionName = "0.9.24"
  }
  signingConfigs {
    if (releaseProps.getProperty("storeFile") != null) create("release") {
      storeFile = file(releaseProps.getProperty("storeFile")); storePassword = releaseProps.getProperty("storePassword")
      keyAlias = releaseProps.getProperty("keyAlias"); keyPassword = releaseProps.getProperty("keyPassword")
      enableV1Signing = true; enableV2Signing = true; enableV3Signing = true
    }
  }
  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.findByName("release")  // no key file -> unsigned release (never the debug key)
    }
  }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  kotlinOptions { jvmTarget = "17" }
  buildFeatures { compose = true; buildConfig = true }
  testOptions { unitTests.isReturnDefaultValues = true; unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("roborazzi.test.record", "true"); it.maxHeapSize = "2g" } }
  lint { abortOnError = false; checkReleaseBuilds = false }
}
dependencies {
  val bom = platform("androidx.compose:compose-bom:2024.12.01")
  implementation(bom)
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.material:material-icons-extended")
  implementation("androidx.compose.animation:animation")
  implementation("com.google.zxing:core:3.5.3")
  implementation("androidx.exifinterface:exifinterface:1.3.7")
  implementation("androidx.activity:activity-compose:1.9.3")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
  implementation("androidx.work:work-runtime-ktx:2.10.0")
  implementation("androidx.profileinstaller:profileinstaller:1.4.1")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
  debugImplementation("androidx.compose.ui:ui-tooling")
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.xerial:sqlite-jdbc:3.47.1.0")
  testImplementation("org.robolectric:robolectric:4.14.1")
  testImplementation("io.github.takahirom.roborazzi:roborazzi:1.39.0")
  testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.39.0")
  testImplementation("androidx.compose.ui:ui-test-junit4")
  debugImplementation("androidx.compose.ui:ui-test-manifest")
}
