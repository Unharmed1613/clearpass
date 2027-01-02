import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Machine-specific settings: SDK path, where the signing key and the Play bundles live.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "eu.clearpass.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "eu.clearpass.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // App signing key, shared by the Play bundle and the website APK; Google Play holds a copy.
        // Key and password are kept outside the repo: appSigning.keystoreProperties in local.properties
        // names the file with storeFile (relative to that file), passwords and alias.
        // Without that entry release builds are left unsigned.
        val releaseProps = localProperties.getProperty("appSigning.keystoreProperties")?.let { file(it) }
        if (releaseProps != null && releaseProps.exists()) {
            val p = Properties()
            releaseProps.inputStream().use { p.load(it) }
            create("release") {
                storeFile = releaseProps.resolveSibling(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            // Own package id, so the debug build installs next to a store version.
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    androidResources { generateLocaleConfig = true }

    // The same tests also run on a device, because Android brings its own XML parser and file system.
    sourceSets.getByName("androidTest") {
        kotlin.directories.add("src/test/java")
        resources.directories.add("src/test/resources")
    }

    testOptions.unitTests.all { it.maxParallelForks = 3 }
}

// The shared test of the info page has spaces in its names, which Android 8 to 10 cannot load. It runs on the PC only.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().matching { "AndroidTest" in it.name }.configureEach {
    exclude("**/info/InfoLinksTest.kt")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.datastore)
    // Suggestions in the keyboard.
    implementation(libs.androidx.autofill)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)

    // Reads and writes KeePass files. Pinned on purpose, see docs/adr/0001.
    implementation(libs.kotpass)
    implementation(libs.okio)
    implementation(libs.coroutines.core)
    // Signs in to Google Drive.
    implementation(libs.play.services.auth)
    // Reads the export of Bitwarden and the answers of the cloud services.
    implementation(libs.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)

    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

// APK for the website (apk/clearpass-release.apk, ignored by Git).
val copyReleaseApk = tasks.register<Copy>("copyReleaseApk") {
    from(layout.buildDirectory.dir("outputs/apk/release")) { include("*.apk") }
    into(rootProject.layout.projectDirectory.dir("apk"))
    rename { "clearpass-release.apk" }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(copyReleaseApk) }

// Copy the Play Store app bundle to playStore.bundleDir from local.properties, else to apk/,
// named with version name and code (clearpass-1.0-2.aab).
val copyReleaseBundle = tasks.register<Copy>("copyReleaseBundle") {
    from(layout.buildDirectory.dir("outputs/bundle/release")) { include("*.aab") }
    into(localProperties.getProperty("playStore.bundleDir")?.let { file(it) } ?: rootProject.file("apk"))
    // Worked out here, because the configuration cache cannot store a reference to the script.
    val name = "clearpass-${android.defaultConfig.versionName}-${android.defaultConfig.versionCode}.aab"
    rename { name }
}
tasks.matching { it.name == "bundleRelease" }.configureEach { finalizedBy(copyReleaseBundle) }
