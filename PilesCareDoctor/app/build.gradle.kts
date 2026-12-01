plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pilescare.doctor"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pilescare.doctor"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // Sign with the shared keystore when GitHub Actions provides it via
    // environment variables, so CI builds install as updates over local builds.
    val signPath = System.getenv("SIGNING_KEYSTORE_PATH")
    if (signPath != null) {
        signingConfigs {
            create("shared") {
                storeFile = file(signPath)
                storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
        buildTypes {
            getByName("debug") {
                signingConfig = signingConfigs.getByName("shared")
            }
        }
    }
}
