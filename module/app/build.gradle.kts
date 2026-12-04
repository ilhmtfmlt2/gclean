plugins {
    id("com.android.application")
}

android {
    namespace = "dev.gclean.module"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.gclean.module"
        // libxposed 的 onPackageReady 是 API 29 起才有；26/27/28 上模块会静默不生效，
        // 与其让 Android 8/9 的用户装了没反应，不如直接标 29。
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(project.property("gclean.storeFile") as String)
            storePassword = project.property("gclean.storePassword") as String
            keyAlias = project.property("gclean.keyAlias") as String
            keyPassword = project.property("gclean.keyPassword") as String
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE*", "META-INF/*.version", "kotlin/**")
        }
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    // 模块 App 侧通过它读写「远程文件」，注入进程再读同一份配置，实现开关跨进程生效。
    // 用 101：102 要求 compileSdk 37，本机 SDK 只有 36；框架向下兼容 101 的 service 协议。
    implementation("io.github.libxposed:service:101.0.0")
}
