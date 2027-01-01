import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Set in settings.gradle.kts: RatingKit-Android's screengeometry, badstate-testing and lint-checks modules were found.
val badstateKitFound: Boolean = gradle.extra.has("badstateKitFound") && gradle.extra["badstateKitFound"] == true

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.inboxiq.app"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.inboxiq.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 31
        versionName = "0.6.17"

        // Native whisper.cpp build for on-device voice-memo transcription (zero network).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DWHISPER_BUILD_TESTS=OFF",
                    "-DWHISPER_BUILD_EXAMPLES=OFF",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                )
            }
        }
    }

    // MID tier's Gemma 3 270M model ships as an on-demand Play asset pack, not an
    // APK asset — it's a ~125MB opt-in download, and this way it never needs the
    // INTERNET permission in this module (Play's own infra handles the transfer).
    // The speech model for voice-to-text (voice_model_pack) is delivered the same way, on first use.
    assetPacks += setOf(":gemma_model_pack", ":voice_model_pack")

    signingConfigs {
        create("release") {
            // Passwords: local.properties, else ~/.gradle/gradle.properties (ANDROID_UPLOAD_*), so a clean worktree can sign.
            storeFile = file("/Users/sushanthtiruvaipati/Documents/GitHub/AndroidAppKey")
            storePassword = localProps.getProperty("RELEASE_STORE_PASSWORD")
                ?: providers.gradleProperty("ANDROID_UPLOAD_STORE_PASSWORD").orNull
            keyAlias = "androidappkey"
            keyPassword = localProps.getProperty("RELEASE_KEY_PASSWORD")
                ?: providers.gradleProperty("ANDROID_UPLOAD_KEY_PASSWORD").orNull
        }
    }

    // Two shippable variants from one codebase (docs/ARCHITECTURE_RELAY_OPTIONAL.md):
    //  core  - no relay code, no INTERNET permission; what the Play listing describes.
    //  relay - core plus the optional, consent-gated "Connect to Claude" relay (opt-in distribution).
    // Same applicationId and signing, so a user's database carries across variants unchanged.
    flavorDimensions += "distribution"
    productFlavors {
        create("core") { dimension = "distribution" }
        create("relay") { dimension = "distribution" }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Compose compiler version now comes from the org.jetbrains.kotlin.plugin.compose
    // plugin (matches the Kotlin version) — composeOptions/kotlinCompilerExtensionVersion
    // doesn't exist under Kotlin 2.x.

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        // AUTO_RESPONDER_ENABLED: compile the optional "Auto-reply when away" feature in and show it.
        // Debug builds have it on for testing; release builds ship with it OFF unless the owner
        // opts in with -PautoResponder=true (docs/AUTO_RESPONDER.md). Off means no settings entry,
        // no receiver hook and no worker: the code is inert.
        debug {
            buildConfigField("boolean", "AUTO_RESPONDER_ENABLED", (project.findProperty("autoResponder") ?: "true").toString())
        }
        release {
            buildConfigField("boolean", "AUTO_RESPONDER_ENABLED", (project.findProperty("autoResponder") ?: "false").toString())
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    sourceSets {
        // Tests that need RatingKit-Android's test kits (screengeometry, badstate-testing): only compiled when the kit was
        // found (settings.gradle.kts), so a plain clone of this public repo still builds and tests.
        if (badstateKitFound) {
            getByName("test").java.srcDir("src/testKit/java")
            maybeCreate("testRelay").java.srcDir("src/testRelayKit/java")
        }
        // Lets MigrationTestHelper (room-testing) find the exported schema JSON under Robolectric.
        // Debug variant only, so release builds never carry the schema files.
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    lint {
        baseline = file("lint-baseline.xml")
        // RatingKit-Android :lint-checks (when the kit is present): raw "HTTP 500" / "HTTP $code" text shown to the user is
        // an error here, not a warning, and :app:checkNoRawHttpText (part of `check`) fails the build on any finding.
        error += "RawHttpTextInUi"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Keep every language in the bundle so the in-app language picker (and the Android 13+ per-app language setting) can
    // switch to a language other than the phone's languages without falling back to English. With language splits on,
    // Play delivers only the phone's languages.
    bundle {
        language {
            enableSplit = false
        }
    }
}

// Replaces the deprecated android { kotlinOptions { jvmTarget = ... } } block — hard
// compile error under Kotlin 2.x's compiler-options DSL migration.
ksp {
    // Exported Room schemas back the migration tests (see MigrationTest).
    arg("room.schemaLocation", "$projectDir/schemas")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// A store build must carry the real RatingKit, not the no-op stand-in (see settings.gradle.kts).
gradle.taskGraph.whenReady {
    val usesStub = gradle.extra["ratingkitIsStub"] == true || gradle.extra["enjoyIsStub"] == true || gradle.extra["usersignalIsStub"] == true ||
        gradle.extra["updateIsStub"] == true
    val releaseTask = allTasks.any { it.project == project && (it.name.contains("Release") && (it.name.startsWith("bundle") || it.name.startsWith("assemble") || it.name.startsWith("publish"))) }
    if (usesStub && releaseTask && project.findProperty("allowRatingKitStub") != "true") {
        throw GradleException("This release build would use ratingkit-stub, enjoy-stub, update-stub or usersignal-stub (the real RatingKit-Android / UserSignalKit-Android modules were not found). Point -Pratingkit.dir at RatingKit-Android/ratingkit (enjoy, update and whatsnew must sit next to it) and -Pusersignal.dir at UserSignalKit-Android/usersignal, or pass -PallowRatingKitStub=true to build without them on purpose.")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation(project(":ratingkit"))
    implementation(project(":enjoy"))
    // Google Play's own in-app update dialog (RatingKit-Android :update, offline mode). No permission: Play's API talks to the
    // Play Store app, and with remoteFlag = false this module makes no network call of its own.
    implementation(project(":update"))
    // UserSignalKit: the "Send feedback" question (feedback/ExitFeedback.kt). Answers become a mail draft; no network.
    implementation(project(":usersignal"))
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-service:2.8.4")
    implementation("androidx.lifecycle:lifecycle-process:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    // A transitive library pulls androidx.fragment 1.1.0, which lint rejects for registerForActivityResult
    // (backup/restore file pickers). Force a current version.
    implementation("androidx.fragment:fragment:1.8.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // On-device classification (default tier): ONNX Runtime Mobile
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")

    // MMS PDU encoding for send — Apache-2.0 maintained fork of klinker's android-smsmms
    implementation("com.github.FossifyOrg:mmslib:1.0.0")

    // On-device LLM runtime for the MID/HIGH classifier tiers (Gemma 3 270M / Qwen 1.5B)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.15.0")

    // Downloads the on-demand asset packs: gemma_model_pack (MID tier opt-in) and voice_model_pack (first voice-to-text use)
    implementation("com.google.android.play:asset-delivery-ktx:2.3.0")

    // WebSocket client for the cloud MCP relay (inboxiq-mcp-backend). `relay` variant ONLY:
    // the core variant must contain no network client at all.
    "relayImplementation"("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.work:work-testing:2.9.1")
    testImplementation("androidx.room:room-testing:2.8.4")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("org.mockito:mockito-core:5.14.2")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")

    // Bug-prevention plan items 6 and 7. Test and lint only: nothing here reaches the APK.
    if (badstateKitFound) {
        testImplementation(project(":screengeometry"))
        testImplementation(project(":badstate-testing"))
        lintChecks(project(":lint-checks"))
    }
}

// Fails when lint reports RawHttpTextInUi (raw "HTTP <code>" text shown to the user) for the core debug variant, the one the
// store build is made from. Run: ./gradlew :app:checkNoRawHttpText. Without the kit the rule does not exist: says so, passes.
val checkNoRawHttpText by tasks.registering {
    group = "verification"
    description = "Fails if lint found raw HTTP status text in the UI (RawHttpTextInUi)."
    dependsOn("lintCoreDebug")
    val report = layout.buildDirectory.file("reports/lint-results-coreDebug.xml")
    val kit = badstateKitFound
    doLast {
        if (!kit) {
            logger.warn("RawHttpTextInUi: RatingKit-Android lint-checks not found, rule not run")
            return@doLast
        }
        val file = report.get().asFile
        if (!file.exists()) throw GradleException("lint report missing: ${file.path}")
        val hits = Regex("id=\"RawHttpTextInUi\"").findAll(file.readText()).count()
        if (hits > 0) throw GradleException("RawHttpTextInUi: $hits place(s) show raw HTTP text to users. See ${file.path}")
        logger.lifecycle("RawHttpTextInUi: 0 findings")
    }
}
tasks.named("check") { dependsOn(checkNoRawHttpText) }
