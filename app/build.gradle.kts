import java.util.Properties

plugins {
    id("com.android.application")
}

val museGadgetSdkVersion = libs.versions.museGadget.get()

android {
    namespace = "io.echomuse.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.echomuse.app"
        minSdk = 30
        targetSdk = 34
        versionCode = 10
        versionName = "4.0.0"
        resourceConfigurations += listOf("en", "es")
        buildConfigField("String", "MUSE_GADGET_SDK_VERSION", "\"$museGadgetSdkVersion\"")
        buildConfigField("String", "UPDATE_REPOSITORY", "\"Hugopvigo/EchoMuse\"")
    }

    androidResources {
        generateLocaleConfig = true
    }

    lint {
        error += listOf(
            "MissingTranslation",
            "ExtraTranslation",
            "StringFormatInvalid",
            "StringFormatMatches",
            "StringFormatCount",
        )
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
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)
    implementation(libs.muse.gadget.mediartc)
    implementation(libs.muse.gadget.wakeword)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
