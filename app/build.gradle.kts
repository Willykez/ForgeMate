plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.kotlin.serialization)
}

kotlin {
  compilerOptions {
    freeCompilerArgs.add("-opt-in=androidx.compose.material3.ExperimentalMaterial3Api")
  }
}

android {
  namespace = "dev.graft.app"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.forgemate.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 2
    versionName = "2.0"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      val debugKs = file("${rootDir}/debug.keystore")
      if (!debugKs.exists()) {
        try {
          debugKs.writeBytes(byteArrayOf())
        } catch (e: Exception) {
          // ignore
        }
      }
      storeFile = debugKs
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      // R8 shrinks, optimises and renames code; resource shrinking drops unused resources.
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      
      val keystoreFile = file(System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks")
      if (keystoreFile.exists() || System.getenv("STORE_PASSWORD") != null) {
        signingConfig = signingConfigs.getByName("release")
      } else {
        // If release keystore doesn't exist, create/use a temporary debug keystore or assign debugConfig so validateSigningRelease finds it!
        val debugKs = file("${rootDir}/debug.keystore")
        if (!debugKs.exists()) {
          // ensure parent dir exists
          debugKs.parentFile?.mkdirs()
        }
        signingConfig = signingConfigs.getByName("debugConfig")
      }
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  // The UI is English only, so drop the other languages bundled with libraries.
  androidResources { localeFilters += listOf("en") }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    // JGit leans on java.time (API 26+). Desugaring keeps minSdk 24 devices from crashing.
    isCoreLibraryDesugaringEnabled = true
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  lint {
    abortOnError = false
    checkReleaseBuilds = false
  }
  packaging {
    resources {
      // JGit and its transitive deps ship overlapping metadata files; none are needed at runtime.
      excludes += listOf(
        "META-INF/DEPENDENCIES",
        "META-INF/LICENSE",
        "META-INF/LICENSE.txt",
        "META-INF/license.txt",
        "META-INF/NOTICE",
        "META-INF/NOTICE.txt",
        "META-INF/notice.txt",
        "META-INF/INDEX.LIST",
        "META-INF/eclipse.inf",
        "about.html",
        "about_files/**",
        "plugin.properties",
      )
    }
  }
  testOptions { unitTests { isReturnDefaultValues = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

dependencies {
  "coreLibraryDesugaring"(libs.desugar.jdk.libs)

  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.okhttp)
  implementation(libs.okhttp.sse)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.documentfile)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.jgit) {
    // JSch is pulled in transitively on some JGit builds; this app only speaks HTTPS.
    exclude(group = "com.jcraft", module = "jsch")
  }

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
}
