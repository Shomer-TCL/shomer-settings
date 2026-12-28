import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
}

// keystore.properties (not in git) signs a release; the image re-signs with the platform key anyway.
val keystoreProperties = Properties()
val keystorePropertiesFile = project.file("keystore.properties")
val hasKeystore = keystorePropertiesFile.exists()
if (hasKeystore) keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }

// Shomer Settings: the TCL Flip 2's settings app on the Shomer ROM (Android 11). Based on
// NineTailsFlip's settings9 (GPL-3.0). It is a priv-app signed with the platform key in the image,
// so it is never installed or updated on its own.
android {
    namespace = "com.shomer.settings"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.shomer.settings"
        minSdk = 30
        targetSdk = 30
        versionCode = 12
        versionName = "0.1.11"
        testInstrumentationRunner = "com.shomer.settings.ScheduleCheck"
    }

    if (hasKeystore) {
        signingConfigs {
            create("release") {
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The image re-signs it with the platform key either way.
            signingConfig = if (hasKeystore) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            vcsInfo { include = false }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        // Like every Nine app: English-only, screens built in code from string literals.
        disable += "SetTextI18n"
        disable += "OldTargetApi"
        // A setup wizard holds system permissions by design: the image grants them (platform key).
        disable += "ProtectedPermissions"
        // Settings is a platform-signed system app: it holds every permission it declares, and
        // reaches the system's @SystemApi/hidden calls by reflection (compileSdk has no stubs).
        disable += "MissingPermission"
        disable += "PrivateApi"
        disable += "DiscouragedPrivateApi"
        disable += "SoonBlockedPrivateApi"
        disable += "BlockedPrivateApi"
        disable += "WifiManagerLeak"
        disable += "QueryAllPackagesPermission"
        // A ROM's system app, not a Play listing: the image pins the SDK and library versions,
        // and builds must not depend on what lint finds online that day.
        disable += "ExpiredTargetSdkVersion"
        disable += "GradleDependency"
        disable += "NewerVersionAvailable"
        warningsAsErrors = true
        abortOnError = true
    }
}

dependencies {
    implementation(project(":core"))
    // QR codes for joining the hotspot (Apache-2.0; no network, no tracking).
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}
