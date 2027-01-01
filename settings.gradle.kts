pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") } // org.fossify:mmslib (MMS PDU send)
    }
}

rootProject.name = "InboxIQ"
include(":app")
include(":gemma_model_pack")
include(":voice_model_pack")
// RatingKit (in-app review prompts) is a separate repository that is not public. A build finds the real module in this
// order: -Pratingkit.dir=<path> or $RATINGKIT_DIR, ~/Documents/GitHub/RatingKit-Android/ratingkit, ../RatingKit-Android/ratingkit.
// If none exists (any plain clone), ratingkit-stub is used: same API, does nothing. -Pratingkit.dir=stub forces the stub.
// Release builds refuse to use the stub unless -PallowRatingKitStub=true, so a store build can never silently lose the prompt.
val ratingkitRequested: String? = providers.gradleProperty("ratingkit.dir").orNull ?: System.getenv("RATINGKIT_DIR")
val ratingkitDir: File? =
    if (ratingkitRequested == "stub") null
    else listOfNotNull(
        ratingkitRequested,
        "${System.getProperty("user.home")}/Documents/GitHub/RatingKit-Android/ratingkit",
        "../RatingKit-Android/ratingkit",
    ).map { file(it) }.firstOrNull { File(it, "build.gradle.kts").isFile }
include(":ratingkit")
project(":ratingkit").projectDir = ratingkitDir ?: file("ratingkit-stub")
gradle.extra["ratingkitIsStub"] = ratingkitDir == null
if (ratingkitDir == null) logger.warn("RatingKit module not found: building with ratingkit-stub (no review prompts).")
// :enjoy ("Enjoying InboxIQ?") sits next to :ratingkit in the same private repository; enjoy-stub does nothing.
val enjoyDir: File? = ratingkitDir?.let { File(it.parentFile, "enjoy") }?.takeIf { File(it, "build.gradle.kts").isFile }
include(":enjoy")
project(":enjoy").projectDir = enjoyDir ?: file("enjoy-stub")
gradle.extra["enjoyIsStub"] = enjoyDir == null
// :update (Google Play's own in-app update dialog, offline mode: no flag fetch, no What's new card) sits next to :ratingkit
// in the same private repository and needs :whatsnew there at compile time (never started in InboxIQ). update-stub does nothing.
val updateDir: File? = ratingkitDir?.let { File(it.parentFile, "update") }?.takeIf { File(it, "build.gradle.kts").isFile }
val whatsnewDir: File? = ratingkitDir?.let { File(it.parentFile, "whatsnew") }?.takeIf { File(it, "build.gradle.kts").isFile }
include(":update")
project(":update").projectDir = if (updateDir != null && whatsnewDir != null) updateDir else file("update-stub")
if (updateDir != null && whatsnewDir != null) {
    include(":whatsnew")
    project(":whatsnew").projectDir = whatsnewDir
}
gradle.extra["updateIsStub"] = updateDir == null || whatsnewDir == null
// Test and lint kits from the same private repository (bug-prevention plan items 6 and 7, 2027-01-01). None of them reaches
// the APK: :screengeometry and :badstate-testing are testImplementation only, :lint-checks is lintChecks only.
//  - :screengeometry  renders key screens under a 48 dp 3-button bar, gesture insets, dark + German + 1.3x font
//  - :badstate-testing drives screens through offline / error / expired / permission refused / no app / empty / cancelled
//  - :lint-checks     UnguardedStartActivity, RawHttpTextInUi (an error here), ExceptionMessageInUi, SilentCatchInTapHandler
// A plain clone without the kit builds and tests as before: the kit-based tests (app/src/testKit) are simply left out.
val kitRoot: File? = ratingkitDir?.parentFile
val kitModules = listOf("screengeometry", "badstate-testing", "lint-checks")
val kitFound = kitRoot != null && kitModules.all { File(kitRoot, "$it/build.gradle.kts").isFile }
if (kitFound) {
    for (m in kitModules) {
        include(":$m")
        project(":$m").projectDir = File(kitRoot, m)
    }
}
gradle.extra["badstateKitFound"] = kitFound
// UserSignalKit (the "Send feedback" question, app/.../feedback/ExitFeedback.kt) is also a separate, non-public repository.
// Found in this order: -Pusersignal.dir=<path> or $USERSIGNAL_DIR, ~/Documents/GitHub/UserSignalKit-Android/usersignal,
// ../UserSignalKit-Android/usersignal; otherwise usersignal-stub (same API, never grants a question, so "Send feedback"
// opens a plain email draft instead). -Pusersignal.dir=stub forces the stub. Release builds refuse the stub unless
// -PallowRatingKitStub=true (the same switch as the RatingKit stubs).
val usersignalRequested: String? = providers.gradleProperty("usersignal.dir").orNull ?: System.getenv("USERSIGNAL_DIR")
val usersignalDir: File? =
    if (usersignalRequested == "stub") null
    else listOfNotNull(
        usersignalRequested,
        "${System.getProperty("user.home")}/Documents/GitHub/UserSignalKit-Android/usersignal",
        "../UserSignalKit-Android/usersignal",
    ).map { file(it) }.firstOrNull { File(it, "build.gradle.kts").isFile }
include(":usersignal")
project(":usersignal").projectDir = usersignalDir ?: file("usersignal-stub")
gradle.extra["usersignalIsStub"] = usersignalDir == null
if (usersignalDir == null) logger.warn("UserSignalKit module not found: building with usersignal-stub (feedback row opens a plain email).")
