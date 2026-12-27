plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // #1517 — @Serializable models for the offline benefits corpora
    // (screener / letter decoder / call cards). Same plugin core-data
    // and source-notion already apply; the kotlinx-serialization-json
    // runtime was already a feature dependency.
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "in.jphe.storyvox.feature"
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


    buildFeatures {
        compose = true
        // BuildConfig generation kept on for the feature module. The
        // earlier #529 compile-time gate on the on-reader DebugOverlay
        // (BuildConfig.DEBUG && debugEnabled in HybridReaderScreen) was
        // removed in v0.5.58 — JP relies on the overlay as diagnostic
        // gold on the same APK end users run, so the Settings →
        // Advanced toggle is now the sole gate (default false, see
        // UiSettings.showDebugOverlay). Leaving `buildConfig = true`
        // costs nothing and keeps the field available for future
        // variant-aware UI affordances without a build-script flip.
        buildConfig = true
    }

    lint {
        // #1582 — EN↔ES parity gate. lint.xml pins MissingTranslation at
        // error; lint-baseline.xml holds the known backlog (#1583) so only a
        // NEW untranslated string fails. CI's "Translation parity" job runs
        // `lintDebug -Pcandela.lint.translationsOnly` (only this check, so the
        // rest of lint's backlog can't redden it). As #1583 lands, regenerate
        // the baseline to shrink it:
        //   ./gradlew :app:updateLintBaseline :feature:updateLintBaseline -Pcandela.lint.translationsOnly
        lintConfig = rootProject.file("lint.xml")
        baseline = file("lint-baseline.xml")
        if (providers.gradleProperty("candela.lint.translationsOnly").isPresent) {
            checkOnly += "MissingTranslation"
            checkDependencies = false
            checkTestSources = false
        }
    }

    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/kotlin")
        }
    }

    testOptions {
        unitTests {
            // JVM unit tests run against android.jar's stub classes, where
            // every Android-framework method throws "Method ... not mocked"
            // by default. RealBrowsePaginator's failure-path calls
            // android.util.Log.w(...) — production-correct logging that
            // would otherwise crash JVM tests. Returning defaults for
            // unmocked Android methods is the standard AGP pattern (see
            // "Unit testing your app" docs), not lazy mocking — adding
            // Robolectric just to mock android.util.Log would be heavier
            // than the surface here justifies.
            isReturnDefaultValues = true
            // #1661 — the Compose-UI test toolchain (createComposeRule under
            // Robolectric) needs the merged resources + manifest on the
            // unit-test classpath to inflate its host activity. Mirrors
            // core-playback's Robolectric testOptions.
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

dependencies {
    implementation(project(":core-ui"))
    implementation(project(":core-data"))
    implementation(project(":core-llm"))
    implementation(project(":core-playback"))
    implementation(project(":core-sync"))
    // Issue #117 — EPUB export use case + writer. Pulled in here so the
    // FictionDetail "Export as EPUB" menu can call the use case directly
    // from its ViewModel without routing through the :app module.
    implementation(project(":source-epub-writer"))

    // Issue #464 — Craigslist regional-feed template picker. The curated
    // region + category catalogue lives in `:source-rss/templates/`; the
    // Browse → RSS bottom sheet reads it directly so the data stays in
    // one place (the source module that owns the URL composition rule).
    implementation(project(":source-rss"))

    // Issue #995 — OCR scan-to-read. The capture screen consumes the
    // OcrDocumentStore / OcrPage types + OcrTextParser to turn a ML Kit
    // recognition into a persisted document; the recognizer itself
    // comes from :core-data (the OcrTextRecognizer seam). CameraX drives
    // the capture surface (camera-view's PreviewView + CameraController).
    implementation(project(":source-ocr"))
    implementation(libs.bundles.camerax)
    // #1513 — ML Kit Document Scanner (Play services) drives the
    // scan-to-PDF capture UI (edge detection + shadow removal + multipage).
    // No camera permission needed; de-Googled devices use the gallery-pick
    // fallback in DocScanScreen.
    implementation(libs.mlkit.document.scanner)
    // Issue #1367 — Recording mode adds video capture on top of the OCR
    // preview stack: LifecycleCameraController.startRecording needs the
    // camera-video artifact (Recorder / MediaStoreOutputOptions / AudioConfig).
    implementation(libs.androidx.camera.video)

    implementation(libs.androidx.core.ktx)
    // #1585 — per-app language override (AppCompatDelegate.setApplicationLocales).
    // Already in :app's graph, so this adds no APK weight.
    implementation(libs.androidx.appcompat)
    implementation(libs.bundles.lifecycle)
    implementation(libs.bundles.coroutines)
    // Issue #216 — tool-call argument shapes round-trip through
    // [kotlinx.serialization.json.JsonObject]; the chat ViewModel
    // and tool handlers need direct access.
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)

    // #1507 — Chrome Custom Tabs for the Notion OAuth consent launch from
    // the Browse manage sheet (already a dep in :app; :feature needs its own).
    implementation(libs.androidx.browser)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Issue #1142 — OSS licenses screen. -compose-m3 provides the
    // `LibrariesContainer` M3 list UI; -core provides the `Libs` model the
    // screen receives (loaded from R.raw.aboutlibraries up in :app, where
    // the plugin aggregates the full dependency graph).
    implementation(libs.aboutlibraries.core)
    implementation(libs.aboutlibraries.compose.m3)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.kotlinx.serialization.json)

    // #1661 — Compose-UI test toolchain for :feature (deferred from Voice
    // Notes Phase 4). Robolectric hosts createComposeRule() as a JVM unit
    // test — no emulator: the Compose BOM pins ui-test-junit4 (createComposeRule
    // + onNode*/assert* matchers), ui-test-manifest supplies the empty
    // ComponentActivity the rule drives, and robolectric + the
    // isIncludeAndroidResources testOption above give the SDK-36 sandbox its
    // resources. NOTE (project memory): CI *compiles* these (Test Compile job)
    // but the SDK-36 Robolectric sandbox needs local JDK 21 to *execute*
    // (JDK 17 fails at classMethod) — so green CI proves the toolchain is
    // wired, and running the Compose tests is a local-JDK21 concern.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
