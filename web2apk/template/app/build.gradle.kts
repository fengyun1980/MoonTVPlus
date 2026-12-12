plugins {
    id("com.android.application")
}

android {
    namespace = "com.web2apk.shell"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.web2apk.shell"
        minSdk = 23
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/release.jks")
            storePassword = "moontvplus2026"
            keyAlias = "moontvplus"
            keyPassword = "moontvplus2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
        // 供“网址转APK”生成器使用的未签名模板
        create("shell") {
            initWith(getByName("release"))
            signingConfig = null
            isDebuggable = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.webkit:webkit:1.11.0")
}
