import java.util.Properties

plugins {
    id("com.android.application")
}

val museGadgetSdkVersion = "v0.4.0"

android {
    namespace = "io.echomuse.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.echomuse.app"
        minSdk = 30
        targetSdk = 34
        versionCode = 3
        versionName = "2.0.0"
        resourceConfigurations += listOf("en", "es")
        buildConfigField("String", "MUSE_GADGET_SDK_VERSION", "\"$museGadgetSdkVersion\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    val keystorePropsFile = rootProject.file("keystore/keystore.properties")
    val hasReleaseKeystore = keystorePropsFile.isFile
    if (hasReleaseKeystore) {
        val ksProps = Properties().apply {
            keystorePropsFile.inputStream().use { load(it) }
        }
        signingConfigs {
            create("release") {
                storeFile = rootProject.file("keystore/${ksProps.getProperty("storeFile")}")
                storePassword = ksProps.getProperty("storePassword")
                keyAlias = ksProps.getProperty("keyAlias")
                keyPassword = ksProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.github.nuitsjp.muse-gadget-android:media-rtc:$museGadgetSdkVersion")
    implementation("com.github.nuitsjp.muse-gadget-android:wakeword:$museGadgetSdkVersion")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
