plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "in.jphe.storyvox.source.ocr"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }   // 37.1: compose 1.13 needs it; targetSdk and minSdk are unchanged
    }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core-data"))
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Issue #995 — emits the @SourcePlugin → @IntoSet
    // SourcePluginDescriptor Hilt module for OcrSource (Phase 2 of the
    // plugin seam, #384). Legacy @IntoMap binding lives in di/OcrModule.kt.
    ksp(project(":core-plugin-ksp"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
