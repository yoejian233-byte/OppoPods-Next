plugins {
    alias(libs.plugins.agp.lib)
    alias(libs.plugins.kotlinSerialization)
}

android {
    namespace = "moe.chenxy.melody.core"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        minSdk = 35
    }

    buildFeatures {
        buildConfig = false
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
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

dependencies {
    implementation(libs.coreKtx)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
