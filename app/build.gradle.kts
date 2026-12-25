import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// ── 签名 ───────────────────────────────────────────────────────────────
// 凭据在仓库根的 keystore.properties（已 gitignore），keystore 文件本身在仓库之外。
// 刻意让 debug 与 release 用**同一套签名**：不同签名不能互相覆盖安装，
// 切换时必须卸载 → 本地数据全丢。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val releaseStoreFile = keystoreProps.getProperty("storeFile")?.let { file(it) }
val hasReleaseSigning = releaseStoreFile?.exists() == true

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.detekt)
}

android {
    namespace = "com.zzupocket.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zzupocket.app"
        minSdk = 31
        targetSdk = 36
        versionCode = 137
        // 版本号不带 -P6 那种阶段后缀（阶段划分是 docs 的事）；预发行用标准 rc 标记（如 0.33.0-rc1），
        // AppUpdate.compareVersions 对它有专门规则：rc < 同号正式版，正式版发布后已装 rc 的用户能看到红点。
        // ⚠️ 升级判断只认 versionCode（Android 的规则），versionName 是给人看的；
        // 所以改名号（哪怕是"变小"的数字）都不会影响覆盖安装，每次发版 versionCode 必须 +1。
        versionName = "1.0.0-rc1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("zzupocket") {
                storeFile = releaseStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("zzupocket")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("zzupocket")
            } else {
                logger.lifecycle("⚠️ 未找到 keystore.properties，release 包将使用 debug 签名")
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            // 纯 JVM 单测里 android.util.Log 等桩方法默认抛 "Stub!"，
            // 会把「测 ViewModel」这条路的每一行 Log.i 都变成异常。
            // 打开后桩方法返回默认值（Log.i 返回 0），ViewModel 单测才能跑。
            isReturnDefaultValues = true
        }
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
        )
    }

    sourceSets {
        // Room 的 MigrationTestHelper 要从 androidTest 的 assets 里读 schema。
        // KSP 把 schema 导出到 $projectDir/schemas（见文件底部），但不会自动挂成
        // androidTest 的 assets —— 不接这一步，FocusMigrationsTest 会一直报
        // "Cannot find the schema file in the assets folder"（2026-12-03 修）。
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Room 导出 schema，便于日后写迁移。ksp{} 是项目级扩展，必须放在 android{} 之外。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// ── detekt：静态分析（补齐 Android Lint 之外的一层）────────────────────
// 为什么加：1,600 行的 ScheduleViewModel、1,200 行的 ScheduleGrid，靠人 review 看不完。
// detekt 免费抓：长方法/长参数列表/复杂度过高/重复代码块/空 catch。
//
// 策略是「冻结存量、只拦新增」：
//  - baseline = detekt-baseline.xml 冻结当前全部告警，所以 CI 立刻能绿；
//  - 之后谁引入新告警（或改动触发既有告警）CI 就红。
// 存量清理按类型一批一批来，不在这轮里一次性改 100+ 处。
detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
    baseline = file("detekt-baseline.xml")
    source.setFrom(
        files(
            "src/main/java",
            "src/debug/java",
            "src/test/java",
            "src/androidTest/java",
        ),
    )
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "17"
    parallel = true
    reports {
        html.required.set(true)
        xml.required.set(true)
        txt.required.set(false)
        sarif.required.set(false)
        md.required.set(false)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    // 定时采样电量：学校不提供历史用电量，只能靠自己按点采样差分（每 4 小时一次）
    implementation(libs.androidx.work.runtime.ktx)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Material You 配色生成（由种子色算出整套 M3 浅/深配色，见 ui/theme/MaterialYouScheme.kt）
    implementation(libs.material.color.utilities)

    // 网络（不用 Retrofit：接口少，且 CAS 登录的 POST 走 query string，裸 OkHttp 更直接）
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    // 校园官网只有 HTML 栏目页；Jsoup 仅用于公开资讯的列表/正文解析，不承载登录会话。
    implementation(libs.jsoup)
    implementation(libs.kotlinx.serialization.json)

    // 本地存储
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // ViewModel 单测需要替身：仓库类都是 final class，靠 mockk 的 inline mock 才能替身。
    testImplementation(libs.mockk)

    // 真机自检（androidTest）：像"图书馆会话/记录接口"这类要看设备上的真实登录态与真实
    // 响应的验证，用 instrumentation 比 adb 盲点 UI 可靠得多 —— 依赖直接写死三个，
    // 不进 version catalog（仅此一处用）。
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
