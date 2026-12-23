import java.security.MessageDigest
import java.net.URI

plugins {
    alias(libs.plugins.agp.app)
    alias(libs.plugins.lsplugin.resopt)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.parcelize)
    alias(libs.plugins.compose.compiler)
}

// A clean checkout produces an unsigned APK for detached signing. Never fall back to debug.
val releaseCredentials = listOf("KEYSTORE_FILE", "KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
    .associateWith { providers.gradleProperty(it).orNull }
val signRelease = releaseCredentials.values.any { it != null }
require(!signRelease || releaseCredentials.values.all { !it.isNullOrBlank() }) {
    "Incomplete release credentials. Supply all four signing properties or use detached signing."
}

// Fingerprint the code loaded into each host, not the APK or its version. UI, translations,
// model data and the app's protocol state machine are deliberately outside this boundary.
val runtimeTargets = setOf("BT", "XIAOMI", "MILINK", "SETTINGS")
val hostSources = fileTree("src/main/java") { include("**/*.kt", "**/*.java") }.files +
    rootProject.fileTree("melody-core/src/main/java") { include("**/*.kt", "**/*.java") }.files
val hostDigests = runtimeTargets.associateWith { MessageDigest.getInstance("SHA-256") }
hostSources.sortedBy { it.relativeTo(rootDir).invariantSeparatorsPath }.forEach { source ->
    val path = source.relativeTo(rootDir).invariantSeparatorsPath
    val name = path.substringAfter("/oppopods/")
    val targets = when {
        name.startsWith("ui/") || name.startsWith("runtime/") &&
            name !in setOf("runtime/HostContract.kt", "runtime/FeedbackFaults.kt") ||
            name in setOf("MainActivity.kt", "OppoPodsApp.kt", "PopupActivity.kt", "bluetooth/AudioProtocol.kt") -> emptySet()
        name == "hook/milink/MiLinkDeviceStore.kt" -> setOf("BT", "XIAOMI", "MILINK", "SETTINGS")
        name == "hook/popup/NativePopupTickets.kt" -> setOf("BT", "XIAOMI")
        name.startsWith("hook/milink/") -> setOf("MILINK")
        name.startsWith("hook/settings/") -> setOf("SETTINGS")
        name.startsWith("hook/leaudio/") || name in setOf("hook/A2dpSampleRateHook.kt",
            "hook/HeadsetStateDispatcher.kt", "pods/RfcommController.kt") -> setOf("BT")
        name.startsWith("hook/popup/") || name == "hook/MiBluetoothToastHook.kt" -> setOf("XIAOMI")
        name in setOf("hook/ForceStatusBarHeadsetIconGuard.kt", "hook/BluetoothUpstreamHeadsetHook.kt") ->
            setOf("BT", "XIAOMI")
        else -> runtimeTargets
    }
    if (targets.isNotEmpty()) {
        val bytes = (path + "\u0000" + source.readText().replace("\r\n", "\n") + "\u0000").toByteArray()
        targets.forEach { hostDigests.getValue(it).update(bytes) }
    }
}
val hostRevisions = hostDigests.mapValues { (_, digest) ->
    digest.digest().take(16).joinToString("") { "%02x".format(it) }
}

val feedbackOrigin = providers.gradleProperty("OPPOPODS_FEEDBACK_ORIGIN").orElse("").get()
require(feedbackOrigin.isEmpty() || (
    Regex("https://[A-Za-z0-9.-]+").matches(feedbackOrigin) && URI(feedbackOrigin).host != null
)) { "OPPOPODS_FEEDBACK_ORIGIN must be an HTTPS origin without a path or port." }

android {
    namespace = "moe.chenxy.oppopods"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "moe.chenxy.oppopods"
        minSdk = 35
        targetSdk = 36
        versionCode = 35
        versionName = "2.4.4"
        buildConfigField("String", "FEEDBACK_ORIGIN", "\"$feedbackOrigin\"")
        hostRevisions.forEach { (host, revision) ->
            manifestPlaceholders["runtime$host"] = "v1:$revision"
            buildConfigField("String", "RUNTIME_$host", "\"$revision\"")
        }
    }

    if (signRelease) {
        signingConfigs.create("production") {
            storeFile = rootProject.file(releaseCredentials.getValue("KEYSTORE_FILE")!!)
            storePassword = releaseCredentials.getValue("KEYSTORE_PASSWORD")
            keyAlias = releaseCredentials.getValue("KEY_ALIAS")
            keyPassword = releaseCredentials.getValue("KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        release {
            if (signRelease) signingConfig = signingConfigs.getByName("production")
            ndk.abiFilters.add("arm64-v8a")
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("releaseFast") {
            initWith(getByName("release"))
            signingConfig = null
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
    }

    dependenciesInfo.includeInApk = false

    // Ignore generated YukiHook data left by older checkouts. The current entry
    // point is declared exclusively in META-INF/xposed/java_init.list.
    androidResources.ignoreAssetsPatterns.add("xposed_init")

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/**.version"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            excludes += "okhttp3/**"
            excludes += "kotlin/**"
            excludes += "org/**"
            excludes += "**.properties"
            excludes += "**.bin"
            excludes += "kotlin-tooling-metadata.json"
        }
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
    onVariants { variant ->
        if (variant.buildType == "release" || variant.buildType == "releaseFast") {
            variant.packaging.jniLibs.useLegacyPackaging.set(true)
            variant.packaging.jniLibs.useLegacyPackagingFromBundle.set(true)
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(JavaVersion.VERSION_22.majorVersion)
    }
}

kotlin {
    jvmToolchain(JavaVersion.VERSION_22.majorVersion.toInt())
}

configurations.configureEach {
    exclude(group = "androidx.lifecycle", module = "lifecycle-viewmodel-ktx")
}

dependencies {
    implementation(projects.melodyCore)
    implementation(libs.coreKtx)
    compileOnly(libs.libxposedApi)
    implementation(libs.libxposedService)
    implementation(libs.kotlinx.serialization.json)

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.androidx.activity.compose)

    // MIUIX
    implementation(libs.miuix)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.nav)

    // Earbud model rendering
    implementation(libs.filament)
    implementation(libs.gltfio)
    implementation(libs.filament.utils)

    // HyperOS Focus Island API
    implementation(libs.focus.api)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
