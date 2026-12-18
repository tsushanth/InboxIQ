# What is deployed (InboxIQ)

Newest first. Parity rule: whatever runs in production is on `main` (tree compared for the deployed paths). Releases before 0.6.1 are recorded only as git tags `play/<version>-<code>`.

## 2026-12-18 Play store listing: en-US full description (committed)
- Play store listing, en-US full description updated (committed). Prior text of every locale and the exact change: docs/play-listing-history/2026-12-18-before.json and 2026-12-18-change.md. No build or track change.
- committed through the Android Publisher API on 2026-12-18 (edit 08176300061186979076, commit with changesInReviewBehavior=ERROR_IF_IN_REVIEW); en-US read back from Play equal to the new text, every other locale unchanged. Google reviews listing changes before the store shows them.
- Only the main store listing's en-US fullDescription was written (one short-lived edit, nothing else in it). Custom store listings were not touched.

## Android 0.6.7 (21) 2026-12-18: production completed 100% (straight to 100% on the owner's rule; not through the release-approvals ladder)
- Source: origin/main `3330a72` (#62, squash), tag `play/0.6.7-21`. Built in a clean detached worktree of that commit, `--no-daemon --no-build-cache :app:testCoreDebugUnitTest :app:bundleCoreRelease`, no minify, the gitignored sorting-model file copied in (sha256 `757e9119...dd63`, as for 20), the real `ratingkit` module. `jarsigner -verify` jar verified, certificate SHA-256 `ED:D1:37:83:...:52:F7`, same as 20.
- AAB sha256 `f364df558e77d507a50febceb324654996dd1ae696d428046f92d5a4a3a81295` (Play reported the same). Manifest 0.6.7 (21). Both asset packs in the bundle.
- Upload: `fastlane deploy` failed with "This edit has expired" during the 392 MB upload (nothing committed; read back showed production still 20). Released instead with a Play Developer API script (one edit: bundle upload, production `completed` with the en-US note, commit; edit id 18183592281110910706, about 20:28Z).
- Play read-back after the commit (read-only edit, deleted): production 0.6.7 (21) completed, the only release there; internal still 0.6.5 (19); alpha and beta 16.
- Permissions: same 14 as 20; no `INTERNET`. Only `CrashReports.kt`, its test, the version lines and the changelog changed since `play/0.6.6-20`.
- Data safety: unchanged, "No data collected".
- Release note (en-US): "Crash reports you choose to send now go to our support address, support@scribeai.online. Nothing else changed, and nothing is sent automatically."
- Contents: #62. "Send crash report" emails are addressed to support@scribeai.online (owner decision 2026-12-18) instead of puzzleverseai@gmail.com; the Play listing contact address is unchanged. Routing checked 2026-12-18: Cloudflare Email Routing on scribeai.online has a rule for support@ to the Worker `inbound-reply-webhook`, which forwards to the owner's verified Gmail (and posts sender, subject and body to the calldesk-tech inbound-reply webhook, which acts only on outreach leads). A test from puzzleverseai@gmail.com ran that Worker with outcome ok and no exception, and no bounce came back. Arrival in the destination inbox was not seen. Privacy text: kreative-koala-legal #68 (main `df1eb86`).
- Checks: `testCoreDebugUnitTest` 586 tests, 0 failures. No device run of this build (the change is one string constant, pinned by `CrashReportsTest`).
- NOT verified: as for 20, Gmail's compose screen with the report and a crash in a release build.
- Rollback: a fix or a revert ships as a higher versionCode.

## Android 0.6.6 (20) 2026-12-18: production completed 100% (uploaded straight to 100% by hand on the owner's rule; not through the release-approvals ladder)
- Source: origin/main `d7df519` (#60, squash), tag `play/0.6.6-20`. Built in a clean detached worktree of that commit, `--no-daemon --no-build-cache :app:bundleCoreRelease`, no minify, the gitignored sorting-model file copied in (sha256 `757e9119...dd63`, as for 19), the real `ratingkit` module (no change there since 2026-12-10). Upload key signed: `jarsigner -verify` jar verified, certificate SHA-256 `ED:D1:37:83:...:52:F7`, same as 19.
- AAB sha256 `2a961181dab0cd2cdede3640e3c80c78e5a1b3372e244faf14e8a769449884e9`. Manifest 0.6.6 (20). Uploaded with `fastlane deploy` (production, `release_status: completed`, listing text and images skipped).
- Play read-back after the commit (Play Developer API, read-only edit deleted): production 0.6.6 (20) completed, the only release there; internal still 0.6.5 (19) completed.
- Permissions: the bundle manifest lists the same 14 as 19; no `INTERNET`. Since `play/0.6.5-19` no manifest, dependency or settings file changed (only the version lines in `app/build.gradle.kts`).
- Data safety: unchanged, "No data collected" (the crash report is an email the user sends from their own email app; see DATA_SAFETY.md).
- Release note (en-US): "New: if InboxIQ closes unexpectedly, it offers to send a crash report from your own email app. You see and can edit the report first, phone numbers, email addresses, links and quoted text are removed, and nothing is sent automatically."
- Contents: #60. Redacted on-device crash log (last 5 crashes, 40 kB), one-time prompt after a crash, Settings > Crash reports (Send crash report, Clear crash log), email via ACTION_SENDTO to the Play listing contact address with the report in the editable body. Unredacted `crash_log.txt` files from earlier versions are deleted on start. 14 new strings in all 74 languages, machine-translated, not natively reviewed.
- Checks: `testCoreDebugUnitTest` 586 tests and `testRelayDebugUnitTest` 651 tests, 0 failures (the classification timing benchmark failed once each under machine load, then passed alone). `lintVitalRelease` clean. API 34 Play-image emulator on the Mac mini, core debug build of the same code: debug crash, relaunch, prompt, Send, Gmail answered the intent (no Google account on the emulator, so Gmail stopped at its welcome screen); a stand-in compose app showed the exact recipient, subject and body, with none of the test email, phone, quote, code or link left; Keep/Clear and the Settings section checked.
- NOT verified: Gmail's compose screen with the report (needs a signed-in Google account); a crash in a release build; the translations on screen.
- Rollback: a fix or a revert ships as a higher versionCode.

## Android 0.6.5 (19) 2026-12-15: production completed 100% (raised by the release-approvals engine on its normal 48 h ladder)
- Source: origin/main `1645e68`, tag `play/0.6.5-19`. AAB sha256 `5933583ddd05fd7163b8b18c57ed54416b13ff7cc53e7c5b8ed5447d121123ae`. [ra-completed play/0.6.5-19]
- Every step of the rollout (time at each fraction, gate results, who changed it) is in the release-approvals ledger on the Mac mini; the earlier entry for this versionCode below records the internal upload and its checks.
## Android 0.6.5 (19) 2026-12-15: production inProgress 20% (staged by hand through the Play API on the owner's instruction of 2026-12-14, after the release-approvals engine's checks were run read-only; 0.6.4 / 18 stays completed)
- Source: origin/main `1645e68`, tag `play/0.6.5-19`. AAB sha256 `5933583ddd05fd7163b8b18c57ed54416b13ff7cc53e7c5b8ed5447d121123ae`. [ra-staged play/0.6.5-19]
- Engine checks on 2026-12-15: every check passed. Play read back after the commit: production 0.6.5 (19) inProgress at 0.2, 0.6.4 (18) completed; internal unchanged. Raises are by hand too. The earlier entry for this versionCode below records the internal upload and its checks.
## 2026-12-14 Android 0.6.5 (19), core flavor: Google Play internal testing only

- Internal track only; production was not touched. Play tracks read back after the commit (Play Developer API): internal 0.6.5 (19) completed, the only release there; production 0.6.4 (18) completed, unchanged. Alpha and beta were not read or written. A validate-only run of the same edit (deleted without a commit) passed first. No store listing text, images or metadata were changed.
- Built from commit `1645e6884575088370ec06a44715d63942608dd4`, `main` after #56 (squash; tag `play/0.6.5-19`). Built in a fresh clone at the bump branch commit `69ab8b1`, whose whole tree (`dfaa4018`) and Android tree (`app`, `b9baacda24ecc0f6beed8ca26e0e91fe739d486f`) are identical to that `main` commit. Gradle tasks, `--no-daemon --no-build-cache`: `:app:testCoreDebugUnitTest`, then `:app:bundleCoreRelease`. No minify, the gitignored sorting-model file copied in as for 18 (sha256 `757e9119...dd63`), the real `ratingkit` module.
- AAB sha256 `5933583ddd05fd7163b8b18c57ed54416b13ff7cc53e7c5b8ed5447d121123ae` (Play reported the same sha256 for the uploaded bundle). `jarsigner -verify`: jar verified. Signed with the upload key, certificate SHA-256 `ED:D1:37:83:69:02:CD:88:8B:BF:97:4D:E4:BC:68:11:58:73:BC:A7:DB:F6:66:A3:CF:4D:86:AB:C8:75:52:F7`, same as 18. Manifest 0.6.5 (19). Both asset packs (`gemma_model_pack`, `voice_model_pack`) are in the bundle.
- Permissions added: none. No `INTERNET` permission. The bundle manifest lists 14 permissions; nothing since `play/0.6.4-18` changes a manifest, a dependency or the `ratingkit` module (the 18 AAB itself was not at hand for a file-to-file comparison).
- Release note (en-US): "New: Select all. After you long-press a conversation to start selecting, tap Select all in the top bar to select every conversation in the tab you are viewing, then pin, archive, mute or delete them together."
- Contents: #53. A Select all button in the inbox selection bar: selects every conversation shown in the current tab that is not yet selected; hidden once all are selected. #56. Version lines only (18 to 19, 0.6.4 to 0.6.5).
- Checks: `testCoreDebugUnitTest` 566 tests, 0 failures. `testRelayDebugUnitTest` and lint were not run.
- NOT verified: no device or emulator run of this build was done, so the Select all button has not been seen on a screen. Delivery of the voice pack by Google Play to a device is still untested, as for 18.
- Rollback: a fix or a revert ships as a higher versionCode. Production still serves 0.6.4 (18); to take 19 off internal testing, upload a higher build there.

## 2026-12-11 Android 0.6.4 (18), core flavor: raised from 20% to 100% on Google Play production

- Raised by hand on the owner's instruction on 2026-12-11 ("promote. no users .. test id done. no need to hold"). Not raised by the release-approvals engine's ladder: InboxIQ is manual-only there. The owner's stated reason: no users, and the test id was done.
- Play read-back on 2026-12-11 (read-only edit, closed without a commit): production 0.6.4 (18) completed, the only release on production (the owner's read-back after the raise showed 0.6.2 (16) superseded; 16 is no longer listed on production). Internal 0.6.4 (18) completed. Alpha and beta are still 0.6.2 (16) completed. This supersedes the 2026-12-06 entry below, whose "production at 20%" is no longer true. Same AAB and tag `play/0.6.4-18` (`main` `2d95f38`) as that entry.
- Release-engine hold: removed the same day (`unhold InboxIQ`), so the engine no longer blocks anything on this app. The "InboxIQ on HOLD" sentence in the 2026-12-06 rollback line is out of date.
- NOT verified, and this release is now on every device that gets it: the voice-pack download delivered by Google Play has never been tested on a real phone. The S22's Play account could not reach the internal-testing opt-in, so no Play-delivered install was made. A debug-key 0.6.3 (17) install on that phone showed the Download offer with no progress after about 2 minutes; that was a debug-key install, not a Play-delivered one, so it says nothing for or against Play delivery. Version 18 also added 47 machine-translated languages (#42) that have had no run on a device and no native review.
- Rollback: a fix or a revert ships as a higher versionCode. 0.6.2 (16) is still on alpha and beta.

## 2026-12-06 Android 0.6.4 (18), core flavor: Google Play internal testing, then production at 20% replacing 0.6.3 (17)

- Play tracks read back after each commit (Play Developer API): internal 0.6.4 (18) completed; production 0.6.4 (18) inProgress at userFraction 0.2, 0.6.2 (16) completed. Alpha and beta were left at 16. Before the change production held 0.6.3 (17) inProgress at 0.2 and 16 completed; 18 took the in-progress slot at the same fraction (nothing halted, the fraction was not raised). Devices that already received 17 keep it and are offered 18.
- Built from commit `2d95f38`, `main` after #42 (squash; tag `play/0.6.4-18`), a clean detached checkout, `:app:bundleCoreRelease`, no minify, the gitignored sorting-model file copied in as for 17 (sha256 `757e9119...bd63`), the real `ratingkit` module.
- AAB sha256 `a7605e3ceb005668a784a5f39fed8778f90df308688c1ec69c9b63bd61c57e73`, signed with the upload key (certificate SHA-256 `ED:D1:37:83:69:02:CD:88:8B:BF:97:4D:E4:BC:68:11:58:73:BC:A7:DB:F6:66:A3:CF:4D:86:AB:C8:75:52:F7`, same as 17). Manifest 0.6.4 (18). No `INTERNET` permission; the permission list is the same as 17. Both asset packs (`gemma_model_pack`, `voice_model_pack`) are in the bundle.
- Release note (en-US): "More languages: the app now also supports 47 more languages."
- Contents: #42. 47 more app languages in the main, core and relay source sets plus `locales_config.xml`; all machine translated, none reviewed by a native speaker. No code change otherwise; the speech model still comes from Google Play on first use as in 17.
- Checks: `testCoreDebugUnitTest` 565 tests; `LocalizationParityTest` 5 of 5 pass. One test, `ClassificationBenchmarkTest` (a 10,000-message timing budget), failed on the first run while the machine was under heavy load (load average 13) and passed when run alone (not touched by this change). No lint or device run of this build.
- NOT verified: delivery of the voice pack by Google Play to any device (unchanged from 17: the real-phone Download test is still owed), a device run of 18, the quality of the new translations.
- Rollback: a fix or a revert ships as a higher versionCode; 0.6.2 (16) stays completed on production. The release-approvals engine has InboxIQ on HOLD, so it does not raise this rollout.

## 2026-12-04 Android 0.6.3 (17), core flavor: Google Play internal testing, then production at 20%

- Play tracks read back after each commit (Play Developer API): internal 0.6.3 (17) completed; then production 0.6.3 (17) inProgress at userFraction 0.2, 0.6.2 (16) completed. Alpha and beta were left at 16.
- Review: Play Console Publishing overview at 14:11 PT listed under "Changes in review" the production 20% rollout and the en-US full description, with managed publishing off; at 14:40 PT, after the automatic quick checks, it said the changes were in review. No manual "Send changes for review" step was needed. The review result was not seen.
- Built from commit `7e2ba9d`, whose tree (`768c9083`) is identical to `main` `79d1877` (#39, squash); tag `play/0.6.3-17`. `:app:bundleCoreRelease`, no minify, the gitignored sorting-model file as for 16, the real `ratingkit` module.
- AAB sha256 `8bce1ad2e1f10f0fce1477ba55b6c95c5e18774ae304040387ed4b12708194ea`, signed with the upload key. No `INTERNET` permission. The permission list is identical to 16, both in the bundle manifest and in the Play-generated base APK.
- Release note (en-US): "A much smaller download. Voice-to-text now gets its speech model from Google Play the first time you use it (about 75 MB, English only). If you used voice-to-text before, there is nothing new to download."
- Contents: #39. The speech model moved from the app into the on-demand asset pack `voice_model_pack`.
- Size (`bundletool get-size total`, arm64, en-US, 420 dpi, SDK 34): 106,006,177 bytes for 16, 35,483,974 bytes for 17. The pack is a 70,512,621 byte download. Play-generated base master APK: 89,643,000 bytes for 16, 19,138,476 bytes for 17. The model inside the Play-generated pack has the same sha256 as the file in this repository.
- Checks: `testCoreDebugUnitTest` 565 tests and `testRelayDebugUnitTest` 630 tests, 0 failures; `lintCoreDebug` 0 errors. API 34 emulator with the release bundle minus the sorting-model pack, debug-key signed: 0.6.2 transcribed sample audio; updated to 0.6.3 it transcribed again with no download; a clean install with `bundletool --local-testing` showed the offer, the offline message, downloaded and transcribed from the pack; an install without local testing said it was not installed from Google Play and kept running.
- NOT verified: delivery of the voice pack by Google Play to any device. The Pixel 9 Pro has a sideload signed with a different key, which Play cannot update without an uninstall (not done), and no emulator with a signed-in Play Store was used. Also not verified on a device: Cancel, waiting for Wi-Fi, confirmation, any physical phone. The new strings in 27 languages have had no native review.
- Store listing: one bullet in the en-US full description now mentions the first-use download (mirror in `store-listing/en-US` updated). Other languages unchanged.
- Privacy page section 10: one sentence about the voice model download. kreative-koala-legal `main` `72fe0e1` (#25), Cloudflare Worker version `8cbf7843-ccdb-4ecb-9eff-6042aa13ecbd`; the live page matched `main` afterwards.
- Rollback: a fix or a revert ships as a higher versionCode; until the rollout is raised, most installs stay on 16. Privacy page: `wrangler rollback 6b876e70-45ec-4612-b922-33e1cf3d516f` in that repository. Listing: restore the previous bullet from git history.

## 2026-12-02 Android 0.6.2 (16), core flavor: raised from 50% to 100% on Google Play production
- Raised on the owner's go on 2026-12-02 ("just test on my phone and go 100 on all"; the 48 h floors waived by the owner). Play read back after the commit: production 0.6.2 (16) completed, 0.6.1 (15) replaced. Same AAB and tag `play/0.6.2-16` as below.
- Basis: 0.6.2 could NOT be put on the Pixel 9 Pro (the installed 0.6.1 is a sideload and Play offers no update to it; reinstalling would need an uninstall, which was not done). The installed 0.6.1 launched and went through foreground and background with 0 FATAL or ANR on 2026-12-02. No Play error cluster on the new versionCode (release-approvals evidence, 2026-12-02); Play crash and ANR rates are withheld at our volume, so no rate comparison was possible. The app does not report to the failure reporter; data is thin (about 7 device-days in 28).


## 2026-12-01 Android 0.6.2 (16), core flavor, raised from 20% to 50% on Google Play production

- Raised on the owner's go (Play Developer API edit: 0.6.2 (16) userFraction 0.5, validated, committed). Play read back: 0.6.2 (16) inProgress 0.5, 0.6.1 (15) completed. Same AAB and tag `play/0.6.2-16` as below.
- Basis: about 140 h at 20%, no Play error cluster on 16, the app does not report to the failure reporter, a Pixel launch of the installed 0.6.1 showed no FATAL or ANR (0.6.2 is not installed on that phone). Data is thin: about 7 device-days in the last 28 in the uninstall report; Play crash and ANR rates are withheld at this volume. Not raised to 100%.

## 2026-11-25 Android 0.6.2 (16), core flavor, on Google Play production at 20%

- Play production track read back after commit: 0.6.2 (16) inProgress at userFraction 0.2, 0.6.1 (15) completed. Beta, alpha and internal moved to 16 completed (they held 15). Uploaded with the Play edit API.
- Built from `main` `58b6140` (#34 on top of #33); tag `play/0.6.2-16`. Flavor `core` (`:app:bundleCoreRelease`), clean detached worktree plus the gitignored `gemma_model_pack/src/main/assets/gemma3-270m-it-q8.litertlm` copied from the main checkout (sha256 `757e9119fa5bd667a2774fb470ac4afcd3190a21c677f8e69a5d6bc908abdd63`). The `ratingkit` module is the real one from its local checkout.
- AAB sha256 `88663e1c8bf53a150eff62760f10aff9e1b18e65ff640a5d3b7323c5edfc92ac`, signed with the upload key, manifest 0.6.2 (16), targetSdk 36. No `android.permission.INTERNET` in the merged manifest of either module (base, gemma_model_pack); no permission added compared with the Play-generated APK of 15.
- Release note (en-US): "Typing a number on the New message screen no longer starts a second conversation with someone you already text."
- Contents: #32. Conversations already duplicated are not merged.
- #34: signing passwords fall back to the shared `ANDROID_UPLOAD_*` Gradle properties when `local.properties` has none, so a clean worktree can build.
- Checks: `:app:testCoreDebugUnitTest` 542 tests, 0 failures; `:app:lintCoreDebug` 0 errors; `:app:bundleCoreRelease`.
- NOT verified: any device run of this build (the fix itself was checked on a device on 2026-11-20 with a release build of #32).
- Rollback: halt the rollout; 0.6.1 (15) stays completed.

## 2026-11-19 Android 0.6.1 (15), core flavor, raised to 100% on Google Play production

- Raised from 20% to 100% on the owner's instruction (Play Developer API edit: 0.6.1 (15) set to completed with no userFraction, validated, committed). Play production track read back afterwards: 0.6.1 (15) completed; 0.6.0 (14) is no longer on the track. The release itself is unchanged from the entry below (same AAB, `main` `a5549a0`, tag `play/0.6.1-15`).
- Device check done before the promotion (Pixel 9 Pro, a release APK of the `core` flavor built with `:app:assembleCoreRelease` from a clean worktree at tag `play/0.6.1-15`, signed with the upload key, installed in place over 0.6.0 with data kept; InboxIQ was the default SMS app on a live SIM). Receiving: two picture messages arrived and each was downloaded on the first attempt with outcome SUCCESS, with no parse or persist failure and no retry in the following minutes; both are stored and appear in the conversation. Sending: two picture messages were handed to the platform with no error logged; delivery was confirmed by one of the two recipients on 2026-11-20 (the person at the other end said the picture arrived); the other was not confirmed. 0.6.1 does not log the carrier's result for a sent MMS, so the phone itself cannot show delivery.
- Known: one phone number could appear as two conversations (the same number saved with and without the country code), caused by a number typed on the New message screen not being normalized. Fixed on `main` in #32 (`142ad6af`, 2026-11-20) and checked on the Pixel with a release build; this fix is on `main` but NOT in the 0.6.1 (15) build that is in production, so production still has the bug until the next release. Conversations that are already duplicated are not merged by the fix. Three older pending MMS rows are listed on every download pass but not retried, which is consistent with the 48-hour retry limit; their ages were not checked.
- Not done: a crash or ANR rate review at promotion time (the Play vitals query returned an error).

## 2026-11-18 Android 0.6.1 (15), core flavor, on Google Play production at 20%

- Play production track read back after commit: 0.6.1 (15) inProgress at userFraction 0.2, 0.6.0 (14) completed. Not raised above 20%.
- Built from `main` `a5549a0` (merge of #29 on top of #28, #27, #26, #25, #24, #23); tag `play/0.6.1-15`. Flavor: `core` (`:app:bundleCoreRelease`, no INTERNET permission); the `relay` flavor is not shipped to Play. The built tree equals `origin/main` (later commits, if any, touch docs only).
- AAB sha256 `cb5786bbdfa575ed5d282555e868c8d6b4f8b39a56ab96fdec39c62f0d20d564`, signed with the upload key. The on-demand Gemma model pack is a gitignored asset needed in the build worktree (`gemma_model_pack/src/main/assets/*.litertlm`).
- Checks run: `:app:testCoreDebugUnitTest`, `:app:lintCoreDebug`, `:app:bundleCoreRelease` exit 0 (lint and tests on `98135ff`, identical app code; version bump only after). Device check on `98135ff` (Pixel 9 Pro, in-place update over the sideloaded 0.6.0, SMS role untouched, 10 locales, Inbox list and Settings only, no message content opened): PASS, 0 crash/ANR, no raw tokens, Arabic mirrors. Thread screens and the MMS retry UI were not exercised on device.
- Contents: 280 UI strings moved into resources in 27 locales (machine translations needing native review), model names removed from user-visible text, MMS download retry with backoff plus Retry for a missing picture (#25) and storing the downloaded MMS in the app (#27). Changelog: "More of the app is now translated into your language."
- Rollback: halt the rollout in Play Console (Production > Halt rollout), or re-upload 0.6.0 (14) as the current release with the same API pattern.
