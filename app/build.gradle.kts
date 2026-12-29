import java.time.Duration
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing reads keystore.properties at the repo root (gitignored). Without it the release
// build is left unsigned, so a clone can still build.
val keystoreProps = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }
}

android {
    namespace = "com.brumeh.pocketnuts"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.brumeh.pocketnuts"
        // Pocket Air Mini ships Android 11, Konkr Pocket Advance 12, DMG and Micro 2 13, Vert 14.
        minSdk = 30
        targetSdk = 35
        versionCode = 28
        versionName = "0.9.15"
    }

    signingConfigs {
        if (keystoreProps != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    sourceSets["main"].assets.srcDir("../device-report")
    androidResources {
        // device-report/ also holds the PC wrappers and a README for helpers: only the .sh ships.
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~:!*_pc.bat:!*_pc.sh:!*.md"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // The screen tests read the app's own texts, fonts and assets.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    // The screen tests: the real app on the PC, in Android 13 without a device.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
}

// Which windows the screen tests run in: -Pscreens=all for every shape, language and font size.
// -Pdefects also runs the screen tests of defects the app still has.
tasks.withType<Test>().configureEach {
    systemProperty("screens", providers.gradleProperty("screens").getOrElse(""))
    systemProperty("defects", providers.gradleProperty("defects").getOrElse(""))
    // Robolectric can wait without end after a test, where no test's own timeout reaches. The run of every window is long.
    if (!providers.gradleProperty("screens").isPresent) timeout.set(Duration.ofHours(1))
}

base.archivesName = "PocketNuts-${android.defaultConfig.versionName}"
