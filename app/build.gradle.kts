import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.ansaribilal.soundbooster"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ansaribilal.soundbooster"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "1.0.3"
    }

    signingConfigs {
        create("release") {
            // The signing key never lives in this repository. CI supplies it through
            // environment variables; a local build can use keystore.properties (gitignored);
            // with neither present the release build comes out unsigned.
            val propsFile = rootProject.file("keystore.properties")
            val props = Properties().apply {
                if (propsFile.exists()) propsFile.inputStream().use { load(it) }
            }
            fun setting(key: String, env: String): String? = System.getenv(env) ?: props.getProperty(key)

            val storePath = setting("storeFile", "SOUNDBOOSTER_KEYSTORE_PATH")
            val storePass = setting("storePassword", "SOUNDBOOSTER_STORE_PASSWORD")
            val alias = setting("keyAlias", "SOUNDBOOSTER_KEY_ALIAS")
            val keyPass = setting("keyPassword", "SOUNDBOOSTER_KEY_PASSWORD")

            if (storePath != null && storePass != null && alias != null && keyPass != null) {
                storeFile = file(storePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
        }
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
}
