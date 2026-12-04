plugins {
    id("com.android.application")
}

android {
    namespace = "dev.gclean.module"
    compileSdk = 36

    defaultConfig {
        // 上架 LSPosed 模块仓库用规范包名（GitHub 用户名反向域名）；
        // Java 包名保留 dev.gclean.module，代码不用动
        applicationId = "io.github.ilhmtfmlt2.gclean"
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
            // 口令放在不入库的 keystore/signing.properties，别写进仓库
            val signingFile = rootProject.file("keystore/signing.properties")
            if (signingFile.exists()) {
                val props = signingFile.readLines()
                    .filter { it.contains('=') && !it.trim().startsWith("#") }
                    .associate {
                        val i = it.indexOf('=')
                        it.substring(0, i).trim() to it.substring(i + 1).trim()
                    }
                storeFile = rootProject.file(props["storeFile"] ?: "keystore/gclean.jks")
                storePassword = props["storePassword"]
                keyAlias = props["keyAlias"]
                keyPassword = props["keyPassword"]
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 没有 keystore 时也允许构建（产出未签名 APK），方便别人编译验证
            if (signingConfigs.getByName("release").storeFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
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
    // 仅编译期：给漫剧的原生 RecyclerView 设置页插一行，运行时由宿主提供
    compileOnly("androidx.recyclerview:recyclerview:1.3.2")
    // 模块 App 侧通过它读写「远程文件」，注入进程再读同一份配置，实现开关跨进程生效。
    // 用 101：102 要求 compileSdk 37，本机 SDK 只有 36；框架向下兼容 101 的 service 协议。
    implementation("io.github.libxposed:service:101.0.0")
}
