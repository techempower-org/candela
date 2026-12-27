plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "in.jphe.storyvox.source.github"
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
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.commonmark)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Plugin-seam Phase 2 (#384) — emits the @SourcePlugin → @IntoSet
    // SourcePluginDescriptor Hilt module for GitHubSource. Legacy
    // @IntoMap binding in di/GitHubModule.kt is kept (Phase 3 removes).
    ksp(project(":core-plugin-ksp"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // MockWebServer for DeviceFlowApi + GitHubAuthInterceptor tests (#91).
    // Shares the `okhttp` version ref (same release train that production
    // uses); mirrors the pattern in :core-llm where the LLM provider tests
    // pull mockwebserver explicitly because okhttp is implementation-scoped.
    testImplementation(libs.okhttp.mockwebserver)
    // #1470 — FictionSourceContractTest for the GitHub inbox narrator.
    testImplementation(project(":core-source-testkit"))
}
