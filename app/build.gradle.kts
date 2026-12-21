import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.util.Base64
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

apply(from = "build-logic/tasks-native.gradle.kts")
apply(from = "build-logic/tasks-plugin-dev.gradle.kts")

// 官方默认方案 2.2.2 与 assets/rime 子模块存在同名文件，资源合并器不接受两个源集。
// 先在构建目录生成唯一 assets：复制现有资源，再覆盖官方运行文件。
abstract class PrepareUpstreamAssets : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty
}

val prepareUpstreamAssets = tasks.register<PrepareUpstreamAssets>("prepareUpstreamAssets") {
    dependsOn("buildTrie")
    val baseDir = layout.projectDirectory.dir("src/main/assets")
    val overlayDir = layout.projectDirectory.dir("src/main/assets-upstream")
    outputDir.convention(layout.buildDirectory.dir("generated/upstreamAssets"))
    inputs.dir(baseDir)
    inputs.dir(overlayDir)
    outputs.dir(outputDir)
    doLast {
        val target = outputDir.get().asFile
        check(target.deleteRecursively()) { "Cannot reset $target" }
        baseDir.asFile.copyRecursively(target, overwrite = true)
        overlayDir.asFile.copyRecursively(target, overwrite = true)

        for (dir in listOf("grid_hint", "futo-swipe")) {
            check(target.resolve(dir).deleteRecursively()) { "Cannot remove $dir" }
        }
        val rime = target.resolve("rime")
        val excluded = setOf("t9.schema.yaml", "t9_pinyin.schema.yaml", "pinyin_simp.dict.yaml")
        for (file in checkNotNull(rime.listFiles())) {
            if (file.name in excluded || file.name.startsWith("wubi86") ||
                file.name.startsWith("wubi98") || file.name.startsWith("double_pinyin")
            ) {
                check(file.deleteRecursively()) { "Cannot remove $file" }
            }
        }
        for (id in listOf("abc", "double_pinyin", "flypy", "jiajia", "mspy", "sogou", "ziguang")) {
            val table = rime.resolve("en_dicts/cn_en_$id.txt")
            check(!table.exists() || table.delete()) { "Cannot remove $table" }
        }
    }
}

// 获取 Git 提交哈希
fun getGitHash(): String {
    return try {
        val process = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
            .directory(rootDir)
            .start()
        process.inputStream.bufferedReader().readText().trim()
    } catch (e: Exception) {
        "unknown"
    }
}

// 获取构建时间已移除：构建时刻会写入 BuildConfig 进而进入 classes.dex，
// 破坏 F-Droid 可复现构建（不同环境构建时间不同导致产物不一致）。

// 加载签名配置
val keystorePropertiesFile = rootProject.file("app/keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(keystorePropertiesFile.inputStream())
}

// 自用手机包（BRO-465）：-PownerBuild=N -PownerSigning=<签名配置文件>，只作用于 release。
// 包名加 .owner 后缀（可与官方 com.ximegboard 共存），版本名 1.3.3-owner.N，
// versionCode = 2026121500 + N（只跟 N 走，N 递增即递增）。
// 签名只认 -PownerSigning 指向的仓库外配置；缺文件、缺字段一律编译失败，
// 不退回仓库公开密钥、debug 证书或未签名包。不设 -PownerBuild 时行为不变。
val ownerBuildNumber: Int? = project.findProperty("ownerBuild")?.toString()?.let { raw ->
    raw.trim().toIntOrNull()?.takeIf { it >= 1 }
        ?: throw GradleException("-PownerBuild 要正整数，收到：$raw")
}
val ownerSigningProperties: Properties? = ownerBuildNumber?.let {
    val path = project.findProperty("ownerSigning")?.toString()?.takeIf { p -> p.isNotBlank() }
        ?: throw GradleException("-PownerBuild 必须同时给 -PownerSigning=<签名配置文件路径>")
    val propsFile = File(path)
    if (!propsFile.isFile) throw GradleException("找不到手机包签名配置：$path")
    val props = Properties().apply { propsFile.inputStream().use { s -> load(s) } }
    for (key in listOf("storeFile", "storePassword", "keyAlias", "keyPassword")) {
        if (props.getProperty(key).isNullOrBlank()) {
            throw GradleException("手机包签名配置缺少 $key：$path")
        }
    }
    if (!File(props.getProperty("storeFile")).isFile) {
        throw GradleException("手机包签名配置里的密钥库不存在（$path）")
    }
    for (conflict in listOf("useDebugSigning", "releaseDebuggable", "versionCode", "versionName")) {
        if (project.findProperty(conflict) != null) {
            throw GradleException("-PownerBuild 不能和 -P$conflict 一起用")
        }
    }
    // versionCode 写在 defaultConfig 里，debug 包也会变大；而 debug 包名不带 .owner，
    // 装过一次再装普通 debug 包就会报「不能降级」。所以手机包只许编 release。
    val debugTasks = gradle.startParameter.taskNames.filter { it.contains("debug", ignoreCase = true) }
    if (debugTasks.isNotEmpty()) {
        throw GradleException("-PownerBuild 只用于 release，不能跑这些任务：" + debugTasks.joinToString())
    }
    props
}

android {
    namespace = "com.kingzcheung.xime"
    compileSdk = 37
    // 平台按小版本安装（SDK 里是 platforms;android-37.2），不写 minor 时 AGP 会去找 android-37.0
    compileSdkMinor = 2

    // JVM 单测中未 mock 的 Android 框架方法（如 android.util.Log）返回默认值而非抛异常，
    // 使服务层状态机（如语音收尾流程）可直接实例化测试
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    defaultConfig {
        val imageCommitTrace = ownerBuildNumber != null && project.findProperty("imageCommitTrace") == "true"
        buildConfigField("boolean", "IMAGE_COMMIT_TRACE", imageCommitTrace.toString())
        buildConfigField("boolean", "OWNER_PRIVATE_BUILD", (ownerBuildNumber != null).toString())

        applicationId = "com.ximegboard"
        minSdk = 28
        targetSdk = 35
        versionCode = ownerBuildNumber?.let { 2026121500 + it } ?: 20261215
        versionName = "1.3.3"

        // 插件/方案/布局索引按上游 Xime 3.3.0 的 API 兼容口径判定；
        // 本分支 versionName 已归零为 1.x，不能直接拿它和 minHostVersion 比。
        val hostCompatVersion = "3.3.0"
        buildConfigField("String", "XIME_HOST_COMPAT_VERSION", "\"$hostCompatVersion\"")
        manifestPlaceholders["ximeHostCompatVersion"] = hostCompatVersion

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // 只在单架构构建（-PximeAbi）时显式给 ndk.abiFilters；
        // 多架构走下面的 splits，两者同时设置会被 AGP 判定为冲突。
        val ximeAbiOnly = project.providers.gradleProperty("ximeAbi").orNull
        if (!ximeAbiOnly.isNullOrBlank()) {
            ndk {
                abiFilters += ximeAbiOnly.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            }
        }

        // 构建信息
        buildConfigField("String", "GIT_HASH", "\"${getGitHash()}\"")
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                // 优先使用 storeFile（已存在的 keystore 文件）；否则解码 keyBase64。
                // keyBase64 方式用于 CI/F-Droid 从 secrets 注入签名。
                val storeFileProp = keystoreProperties.getProperty("storeFile")?.let { file(it) }
                storeFile = if (storeFileProp != null && storeFileProp.exists()) {
                    storeFileProp
                } else {
                    keystoreProperties.getProperty("keyBase64")?.takeIf { it.isNotBlank() }?.let { keyBase64 ->
                        val ks = File(layout.buildDirectory.get().asFile, "release-keystore.jks")
                        // 配置阶段就会走到这里，而干净的 CI 工作区里 build/ 尚未创建。
                        ks.parentFile?.mkdirs()
                        ks.writeBytes(Base64.getDecoder().decode(keyBase64.replace("\n", "").trim()))
                        ks
                    }
                }
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
        if (ownerSigningProperties != null) {
            create("owner") {
                storeFile = File(ownerSigningProperties.getProperty("storeFile"))
                storePassword = ownerSigningProperties.getProperty("storePassword")
                keyAlias = ownerSigningProperties.getProperty("keyAlias")
                keyPassword = ownerSigningProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // -PreleaseDebuggable=true：只用于发布前真机自检——release 变体打开 debuggable 后
            // 才能 `run-as` 查看 rime 目录/偏好（否则命令行完全看不到部署进度）。
            // 分发构建不加此属性，保持不可调试。
            if (project.findProperty("releaseDebuggable") == "true") {
                isDebuggable = true
            }
            // -PuseDebugSigning=true：用 debug 证书签 release 变体——与 Android Studio
            // 日常安装同签名，可 adb install -r 原地覆盖 debug 包（体积按 release 算）；
            // 分发构建不加此属性，仍走社区证书，GitHub Actions 使用自己的签名方式。
            signingConfig = when {
                ownerSigningProperties != null -> signingConfigs.getByName("owner")
                project.findProperty("useDebugSigning") == "true" ->
                    signingConfigs.getByName("debug")
                keystorePropertiesFile.exists() ->
                    signingConfigs.getByName("release")
                else -> null
            }
            if (ownerBuildNumber != null) {
                isDebuggable = false
                applicationIdSuffix = ".owner"
                val ownerReleaseVersion = project.findProperty("ownerVersionName")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                if (ownerReleaseVersion != null) {
                    versionNameSuffix = ""
                } else {
                    versionNameSuffix = "-owner.$ownerBuildNumber"
                }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    // NDK 构建配置
    externalNativeBuild {
        cmake {
            path = file("src/main/jni/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // 打包配置
    packaging {
        // 原生库不再解压到 /data/app/.../lib：安装后只保留 APK 内一份。
        // 代价是 APK 里的 .so 不压缩（arm64 包约 +16MB 下载体积），
        // 但按 ABI 安装时整体占用反而少一份解压副本（约 -16MB），且省去安装解压时间。
        jniLibs {
            useLegacyPackaging = false
        }
        // dex 保持压缩：classes.dex 原始 10.0MB、压缩后 4.6MB，省 5.4MB。
        // 代价是首次启动多一次 dexopt（minSdk 28 起系统会缓存）。
        dex {
            useLegacyPackaging = true
        }
    }
    ndkVersion = "29.0.14206865"

    // F-Droid 一致性验证：不在 APK 中写入依赖元数据（Dependency metadata 签名块）。
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // 测试 classpath 包含 main assets，使 T9Decoder() 无参构造可加载 pinyin_lm.bin
    sourceSets {
        // 主资源只读取合并目录：现有 assets 加官方 2.2.2 覆盖，避免同名文件重复。
        getByName("main") {
            assets.setSrcDirs(listOf("build/generated/upstreamAssets"))
            // 英文纠错（BRO-467）：HeliBoard 4.2 官方 APK 原样取出的 libjni_latinime.so，
            // x86_64 / arm64-v8a 各一份。src/main/jniLibs/ 被 .gitignore 整个忽略（ONNX 下载用），
            // 所以单放一个受版本管理的目录；哈希见 assets/english/heli_manifest_v1.json。
            jniLibs.srcDir("src/main/heliJniLibs")
        }
        getByName("test") {
            resources.srcDirs("src/main/assets")
        }
        // 自用包改名「键盘开发版」（BRO-501）：只在 -PownerBuild 时把 src/ownerBuild/res 叠到 release 上，
        // 覆盖 app_name、ime_service_label 及安装向导、关于页里的应用名（含繁体目录）；包名不变，普通包不受影响。
        if (ownerBuildNumber != null) {
            getByName("release") {
                res.srcDir("src/ownerBuild/res")
            }
        }
        // 联想 ONNX 模型不再随包：main assets 里只保留语法模型 assets/gram/。
        // 首次使用联想需在 设置 → 智能 → 智能联想 里下载或导入模型（导入入口不受影响）。
    }
    lint {
        checkReleaseBuilds = false
        checkGeneratedSources = false
        abortOnError = false
        checkDependencies = true
    }

    // 分架构打包。
    // 默认照旧打 4 个 ABI + universal（5 个 APK，约 790MB 产物）；
    // 只装真机时用 -PximeAbi=arm64-v8a 只出一个架构的包，省下大量构建产物空间。
    splits {
        abi {
            // 指了 -PximeAbi 就只按 abiFilters 出单架构包（AGP 不允许两者同时生效）
            isEnable = project.providers.gradleProperty("ximeAbi").orNull.isNullOrBlank()
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            // 不再产出 universal：.so 不压缩后 universal 会到 200MB+，
            // 安装体积比按 ABI 的包多一倍；四个 ABI 已覆盖真机与模拟器。
            isUniversalApk = false
        }
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(prepareUpstreamAssets)
}

android.applicationVariants.all {
    val appName = "XimeGboard"
    outputs.all {
        // -PximeAbi 单架构构建时 splits 关闭、output 上没有 ABI filter，
        // 用构建属性补出真实架构名，避免把 arm64 包命名成 universal。
        val abi = filters.find { it.filterType.toString() == "ABI" }?.identifier
            ?: project.providers.gradleProperty("ximeAbi").orNull
                ?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: "universal"
        (this as BaseVariantOutputImpl).outputFileName = "$appName-$versionName-$abi.apk"
    }
}

// Nightly 构建通过 androidComponents API 覆盖 versionCode/versionName；
// 正式自用版（-PownerBuild=N -PownerVersionName=1.0）仅覆盖 versionName，保持包名与递增 versionCode 以无损继承数据。
androidComponents {
    onVariants { variant ->
        val vc = project.findProperty("versionCode")?.toString()?.toIntOrNull()
        val vn = project.findProperty("versionName")?.toString()
        val ownerVn = if (ownerBuildNumber != null && variant.buildType == "release") {
            project.findProperty("ownerVersionName")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } else null
        if (vc != null && vn != null) {
            variant.outputs.forEach { output ->
                output.versionCode.set(vc)
                output.versionName.set(vn)
            }
        } else if (ownerVn != null) {
            variant.outputs.forEach { output ->
                output.versionName.set(ownerVn)
            }
        }
    }
}
dependencies {
    implementation(project(":plugin-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    // Kotlin stdlib - CRITICAL for plugin compatibility
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.21")
    implementation(libs.kotlinx.coroutines.core)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)

    // Material Icons
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // SavedState
    implementation(libs.androidx.savedstate)

    // ExecuTorch（FUTO 滑动编码器推理；仅 x86_64/arm64-v8a 带原生库）
    implementation("org.pytorch:executorch-android:1.5.1")

    // Coil (Image Loading)
    implementation(libs.coil)

    // OkHttp for WebSocket and model download
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    // okhttp-sse for SSE stream parsing (plugin streaming API)
    implementation("com.squareup.okhttp3:okhttp-sse:5.4.0")
    // Apache Commons Compress for tar.bz2 extraction
    implementation("org.apache.commons:commons-compress:1.28.0")

    // Kaml for YAML parsing
    implementation(libs.kaml)

    // Autofill inline suggestions (API 30+)
    implementation(libs.androidx.autofill)

    // exp4j for calculator expression evaluation
    implementation(libs.exp4j)

    // ZXing for QR code generation
    implementation("com.google.zxing:core:3.5.4")

    // Ktor embedded server for wireless import
    implementation("io.ktor:ktor-server-core:3.6.0")
    implementation("io.ktor:ktor-server-cio:3.6.3")
    implementation(libs.kotlinx.serialization.json)

    // Room 3.0 (SQLite)
    implementation(libs.androidx.room3.runtime)
    ksp(libs.androidx.room3.compiler)

    // Sora Code Editor for YAML viewing/editing
    implementation(platform("io.github.rosemoe:editor-bom:0.24.6"))
    implementation("io.github.rosemoe:editor")
    implementation("io.github.rosemoe:language-textmate")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.mockito:mockito-core:5.24.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:6.4.0")
    // JVM 单测使用真实 org.json 实现（android.jar 内为抛异常的 stub）
    testImplementation("org.json:json:20240303")

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.concurrent:concurrent-futures:1.2.0")
}

// Align concurrent-futures version: espresso 3.7.0 requires 1.2.0
dependencies {
    constraints {
        implementation("androidx.concurrent:concurrent-futures:1.2.0") {
            because("test dependencies (espresso 3.7.0) require 1.2.0")
        }
    }
}