# Quiet Read Current — Buddy source handoff

Source of the 2026-12-28 **Stable Chunk Diagnostic candidate**, based on Liseur v0.40.0 ([upstream source](https://github.com/chmouel/liseur/tree/v0.40.0), MIT LICENSE, UPSTREAM-README.md). This is a candidate for physical QA, not a proven polished release. Actual FOSS app code, resources, schemas, unit and AndroidTest source and fixtures retained. Excludes model weights, APKs, cache, signing/private keys, credentials, temporary files, unrelated user data, release/CI deployment and promotional assets. Export-only changes: public Gradle distribution URL replaces local URI with same pinned checksum; the upstream Play-only analytics token is blanked conservatively (fossDev does not use it); .gitignore excludes model. No app changes beyond previously built candidate.

## Exact evidence
- Owner APK (not included) SHA256 b4daf62221faf9798d380578cbe1934b9e79a2f771344560d765b83b21150136, package com.quietpixel.reader.current, versionCode144, name0.40.0-dev, label Quiet Read Current.
- AndroidTest APK (not included) SHA256 f926a480da9f63bfe652aa025273b84a77b1903966e6d42f27b8140b76147a55.
- Both compiled successfully; 199 local focused tests /16 suites passed. New real Pixel physical scenarios NOT yet run. Digital head results do not prove speaker acoustics.
- Existing installed Current signer certificate SHA256 caa1574f953adc007dee600ba78bf48759675ef230e34e825ca9badc5a2e6021. Private signing key not published. Independently signed APK cannot update installed Current; never uninstall/clear data to get around this. Use trusted same-signed APKs for device test, or separately authorize a distinct test package.

## Rebuild on host
Used Temurin JDK17 17.0.21.1+2, Gradle wrapper9.9.3 (pinned SHA), AGP9.5.3, SDK37.1, build-tools37.0.0 and36.0.0, platform-tools37.0.4, Readium3.4.0, MediaPipe Tasks Audio1.4.0. Dependencies pinned in gradle/libs.versions.toml; normal repositories settings.gradle.kts. Validated build used SHA-verified offline Maven cache; clean online build requires access to these repositories and exact SDK packages. Not a bit-for-bit signed APK guarantee. No private cache included. On x86_64 Linux host configure SDK/JDK:
```sh
sdkmanager "platforms;android-37.1" "build-tools;37.0.0" "build-tools;36.0.0" "platform-tools"
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
./prepare-model.sh
./gradlew --no-daemon --no-configuration-cache --max-workers=4 -Pkotlin.compiler.execution.strategy=in-process :app:assembleFossDev :app:assembleFossDevAndroidTest
```
If SDK package/repository inaccessible stop; don't substitute unverified versions or mirrors.

Model: hexgrad/Kokoro-82M converted by litert-community/Kokoro-82M (Apache-2.0) pinned revision bf1c2405642aa310bd210205c22d3ae1abc253fb, filename kokoro_int8_fp16.litertlm, local target app/src/main/assets/quiet-kokoro.litertlm, 294783298 bytes, SHA256 e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1. Model notice/license/card in app/src/main/assets/licenses. `./prepare-model.sh` obtains exact pinned URL and verifies both size/hash, or use `./prepare-model.sh /path/to/verified/model`. Public asset availability not independently re-downloaded in this handoff. If unavailable, request trusted exact file. No model weights published. Existing public-domain sample catalog/font licenses preserved in app/src/main/assets/samples and licences. Native .so supplied by Maven prebuilt AARs.
 
The verified host JDK executable and SDK aapt/aapt2/zipalign/adb are x86-64 GNU/Linux ELF. Pixel ARM64 Android cannot run this exact toolchain natively in proot. A compatible alternative ARM64 toolchain or emulator would require separate validation; no NDK compilation needed, app itself targets arm64-v8a. Host builds and physical Pixel tests recommended. Faster phone CPU ≠ faster compatible build.

## Local tests (serial memory-safe)
```sh
./gradlew --no-daemon --no-configuration-cache --max-workers=1 -Pkotlin.compiler.execution.strategy=in-process :app:testFossDevUnitTest --tests '*AudibleWordMarkTest' --tests '*AudibleWordPositionTest' --tests '*SeekReadyCacheTest' --tests '*ReadAloudPlaybackTest' --tests '*SpeechTtsEngineTest' --tests '*UtterancePrefetcherTest' --tests '*ViewportSeekIntentTest' --tests '*ModeSpeedStateTest' --tests '*ReadAloudSpeedTest' --tests '*PcmOutputTest' --tests '*PcmOutputConstructionTest' --tests '*ListeningPresentationTest' --tests '*AppSettingsRepositoryTest' --tests '*AudiobookSessionTest' --tests '*HeardViewportPermissionTest' --tests '*QuietRunScannerTest'
```

## Buddy physical Pixel test
Use trusted same-signed APK pair (hashes above), Android shell-level instrumentation access through authorized ADB or supported Buddy capability; check `pm list instrumentation`. Do not assume permission or root/grant new dangerous permissions. No data clear/uninstall, no APK publication authorized. One method at a time:
```sh
am instrument -w -r -e class 'com.chmouel.liseur.QuietPixelPlaybackTest#splitSentenceFollowsAudibleHead' com.quietpixel.reader.current.test/androidx.test.runner.AndroidJUnitRunner
am instrument -w -r -e class 'com.chmouel.liseur.QuietPixelPlaybackTest#splitSentenceAtReadAlongSpeed' com.quietpixel.reader.current.test/androidx.test.runner.AndroidJUnitRunner
am instrument -w -r -e class 'com.chmouel.liseur.QuietPixelPlaybackTest#splitSentenceAcrossInlineNodes' com.quietpixel.reader.current.test/androidx.test.runner.AndroidJUnitRunner
```
Do not run whole class by accident (also contains 20-minute scenario). Tags QuietSplitGate, QuietWordTiming. Tests require actual measured page break in one same PCM request with native synthesis, monotonic audible estimates and >5 glyph matches before/after, applied full-chunk decoration through word gap. Plain 1x/1.25x and inline 1.25x use same 532-char/86-word synthetic passage SHA e4bc9f21b1b47d580f2a63e78022a304b1323735f3b2eae4ad98de5ec511dbb8. <=1s page-turn tolerance is diagnostic rejection threshold, not polished acceptance; log real timing. Punctuation quiet-run vs head starvation signals are digital diagnostics not acoustic proof.

Before actual phone test pause narration/return Library. Record selected book, provider, voice, read-along speed and font; test imports distinct synthetic titles quiet-split, quiet-split-fast, quiet-split-inline, sets provider device, voice af_heart and 1x/1.25x read-along. Restores previous font finally, other settings and active book need restoration. Don't remove user books; remove only clearly identified synthetic entries if requested. Normal app diagnostics are disabled; synthetic-only capture is consented.

### Buddy harness preflight (before measuring playback)
- Check Buddy version, actual display, and audio route. Its [background-mode guide](https://github.com/ghorbelhamdi/buddy-android/blob/main/docs/GUIDE.md#background-mode) documents default target-app muting on hidden displays and a mute-restoration defect in Buddy 2.4.0–2.7.0. A hidden display or unexpectedly muted app is a harness limitation, not proof of narrator failure. Use the real display and normal speaker/headphone route for visible page-turn and audible-quality judgments; do not change device-wide audio/debugging settings to manufacture a passing test.
- Verify both signed APK hashes, installed package and registered instrumentation before starting. This branch contains source, not the signed APK pair. Buddy's phone-shell tool has a five-minute per-command bound; launch the three short cases individually. Use an already supported longer runner for the 20-minute scenario and report any harness timeout separately from actual playback stalls.
- Before testing an existing installation, verify a supported way to record and restore the touched provider, voice, read-along rate, font, current book/location and paused state without exposing private book text. A test crash can skip cleanup. If safe restoration cannot be assured, use an explicitly approved isolated test installation instead. Restore the original book silently rather than unexpectedly resuming playback. Keep tests and exported logs scoped to synthetic fixtures.

## Review starting points
- app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt, HeardViewportPermission.kt, SpokenPassage.kt
- app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayback.kt, KokoroDeviceTts.kt, KokoroPunctuationAudit.kt, PcmOutput.kt
- app/src/androidTest/kotlin/com/chmouel/liseur/QuietPixelPlaybackTest.kt and app/src/androidTest/assets/quiet-split*.epub
- app/src/test/kotlin/com/chmouel/liseur/reader/HeardViewportPermissionTest.kt and tts/QuietRunScannerTest.kt
- SOURCE-SHA256SUMS.txt integrity manifest.
