# Quiet Read — independent engineering and UX review

**Review snapshot:** 0.64 diagnostic, December 27, 2026. Not a production release. The owner rejected 0.63 on his actual phone. The fixes in 0.64 are source- and host-tested, but not yet accepted on a physical Pixel. Do not assume that passing the existing automated tests means the product works.

## Assignment

Act as a skeptical senior Android/Readium/audio engineer and product designer. Review the implementation from first principles, reproduce what you can, identify the most consequential architectural and UX problems, and recommend the smallest robust fix or a replacement architecture if this one is fundamentally misdirected. Prioritize observed user experience, not test counts. Cite exact files/functions/lines, distinguish confirmed defects from hypotheses, and return a prioritized remediation/checklist with an independently verifiable acceptance plan. You may propose major redesigns. Do not endorse the implementation just because it is elaborate.

## What this product is supposed to be

An offline-first, calm, exceptionally good native e-book reader for a Pixel 11 running Android 17 (API 37). The purpose is to make reading easier and more rewarding than mindless scrolling, not turn reading into another gamified obligation. Books are local EPUBs, with readable typography, thoughtful spacing, night mode, easy import/library, contents/search/bookmarks, and low-friction exact resume. Three interchangeable modes share a single semantic location: silent text, immersive narrated read-along, and audio-only. They must feel like one book, not separate players. Narration must preserve natural English/Spanish prosody, work offline, continue seamlessly, follow the visible text, and respect manual reading navigation. The owner prefers Supertonic 3's voice; intelligibility, naturalness, and speed matter more than keeping a particular engine. Optional AI belongs in margins or chapter breaks, never in the main reading surface, and must not block offline use. Do not expand AI scope until ordinary reading works.

## What the owner actually observed

- Earlier pilots: tapping Library did nothing after EPUB import; accidental detours back to library; inaccessible contents/navigation; narration failed with `IllegalStateException`.
- 0.56 and subsequent pilots: narration was laggy, stopped unexpectedly, read-along didn't keep up or advance pages reliably.
- 0.58–0.63: manually swiping to a page could leave the narration at an unrelated old passage; there were unnatural pauses and prosody resets at block boundaries, even when the PCM gap itself was small.
- 0.63 on December 27: starting narration takes too long; scroll to a page and narration starts in some random place; permanent menu bars consume excessive space. Owner explicitly rejected the experience.
- Earlier status/gesture-bar overlaps were reported; safe insets must hold on actual device. Don't optimize for a generic Android screenshot at the expense of this phone.

## Current baseline and evidence

The source included here is the 0.64 debug diagnostic snapshot, derived from the rejected pilot and kept separate from prior installs. Its package is `com.quietpixel.reader.loop64`, versionCode 64, versionName `lab-0.64-reading-first`, arm64-v8a, target/compile SDK 37. It has no INTERNET/ACCESS_NETWORK_STATE permission. **Do not install over another package, update the owner's device, or treat ephemeral debug signing as a stable release strategy.** Some historic docs/variant labels mention old version numbers; the default diagnostic application ID in app/build.gradle is authoritative. The old pilot/stable variants are not release candidates.

Real-device history: The 0.61 Firebase diagnostic failed strict acceptance despite an audio-to-page-turn timing datapoint of 121 ms; the independent visible viewport check failed, active seek took 18.136 seconds, and paused-map target diverged from actual viewport. 0.63 passed host/framework checks but failed in actual owner use. The current 0.64 exact diagnostic APK was compiled and checked for package, ARM64, debug signature, alignment, CRC, and permissions. It has not yet been tested on a physical Pixel. Five free physical Firebase tests were used on Dec 27. The next test should use the same authorized free project and exact model/API only when quota resets. Do not incur billing, start another project to evade quota, or upload owner books.

0.64 changes (review these particularly carefully):
1. `PageNarrationAnchor.kt` measures actual rendered first-visible word at current viewport, including scrolling and nonzero horizontal offsets, and uses nearest authored block selector with an exact quote across inline formatting. `MainActivity.beginVoice` passes this point through `NarrationService.Port.startAtVisible`. A stale saved progression of 1.0 previously allowed Readium's HTML content iterator to start at the resource end even with the CSS selector; stale progression/fragments are removed when making the new locator. Exact selection is required; failing visibly is preferable to speaking randomly.
2. MainActivity now reserves one compact 48dp bottom row (Library, Contents, Listen/Pause, Aa, overflow). Other controls are meant to live in the menu or transient overlays; switching modes/preparing/error must not alter reading viewport or reflow pages. Quiet mode can hide the row. Assess actual discoverability/labels, tap targets, overflow, status and screen area; don't simply accept this implementation.
3. Narration starts PCM as soon as available, removing an intentional short initial clip hold of up to ten seconds and synchronous successor forecast. Prewarm local voice/aligner weights when already reading; no audible output or focus before explicit play. This does not prove real neural latency is acceptable.
4. Native diagnostic is now intended to silently move to a noninitial page, independently read its DOM viewport, tap actual Listen, verify first audible range and stable view height, and test automatic/manual/paused turns. Review whether the oracle is genuinely independent; metadata/AudioTrack callbacks are not the acoustic signal itself.

Current focused checks: 40 framework/JVM tests across 4 suites (NarrationContinuityRuntimeTest, QuietCanvasRuntimeTest, SegmentLookaheadRuntimeTest, ViewportProbeGeometryTest) completed without failure; 5 physical scroll positions and 6 realistic paginated layouts passed a Chromium host check using pinned Readium CSS. These are regression evidence, not physical acceptance. Original 0.63 test counts are intentionally not a quality claim. Relevant output in `QUIET-READ-0.64-FOCUSED-TESTS.txt` and `QUIET-READ-0.64-HOST-GEOMETRY.txt`.

## Where to inspect

Primary project: `source/readium-probe/` in the review bundle (all subsequent paths relative to `source/`). Package source path: `app/src/main/java/com/quietpixel/readiumlab/`.

- `MainActivity.kt`: UI, reader/library/menu, insets, modes, navigation/position, `beginVoice`, manual turn, `showAudible`, layout. It has become large: look for inconsistent state owners and races.
- `PageNarrationAnchor.kt`: exact DOM/viewport anchors, text matching and page boundary split. `ReaderAnchor.kt`, `ManualReadAlongTurn.kt`, `BookPositions.kt`, `FixtureStore.kt`: semantic cursor and persisted book selection.
- `NarrationService.kt`: service binder, handoffs, focus, ownership, start/pause/seek and playback state; `LocalNeuralEngine.kt`, `SupertonicNarrator.java`, `ContextAudioCache.kt`, `NextNarrationPassage.kt`, `SerializedNarrationResource.kt`: generation pipeline, staging, caching, warm resources. `SpeechSegments.java`, `NarrationPassageTokenizer.kt`, `LocalSpeechAligner.java`, `SpeechAlignment.java`, `AlignedSpeechRanges.kt` and the PCM stream classes: token/sentence/prosody alignment and output. `DeviceOfflineVoice.kt` is an alternative platform voice path.
- `readium-probe/app/src/debug/java/com/quietpixel/readiumlab/NativeScenarioActivity.kt` and `app/src/androidTest/java/com/quietpixel/readiumlab/PhysicalNarrationAcceptanceTest.kt`: physical synthetic tests. `verify-page-probe-host.py` and the focused tests above: host/JVM evidence. Other tests are provided for review.
- `readium-probe/app/src/main/assets/fidelity.epub` and test resource EPUBs are synthetic fixtures, not imported books.
- Historic architecture notes and reference experiments are included for context. The top-level README predates the current native app; READ THIS HANDOFF first.

## Build and review without installing anything

Pinned dependencies: Kotlin Gradle plugin 2.4.20, AGP 9.3.1, Gradle 9.7.0, JDK 21, Android SDK 37.0/build-tools 37.0.0, Readium Kotlin Toolkit 3.4.0, sherpa-onnx 2.0.4, Supertonic 3 int8 voice model, on-device Whisper Tiny cross-attention alignment. See `readium-probe/settings.gradle`, `app/build.gradle`, `restore-integrated-build.sh`.

This public review snapshot excludes private signing keys, user books, accounts, caches, SDK, compiled APK and large model weights. See ASSETS.md for the binary asset manifest and how to restore model weights. The code and fixtures are for review/testing; this is not a production build. To rebuild on Linux, examine the dependency restore script before running it. `bash restore-integrated-build.sh --deps-only` fetches vendor dependencies and voice assets using pinned hashes. It does not install on a device. Separately restore the offline alignment model archive into `readium-probe/app/src/main/assets/quiet-alignment-whisper-tiny/` (inspect its internal paths first); compare every file against the included `SHA256SUMS`. See its `NOTICE.txt` for the official model and export method if rebuilding it yourself. The source can be statically reviewed without these weights.

From the `source/` directory inside the review archive, with restored dependencies (Linux):
```sh
export JAVA_HOME="$PWD/toolchain/jdk"
export GRADLE_USER_HOME="$PWD/toolchain/gradle-home"
export ANDROID_HOME="$PWD/toolchain/sdk"
export ANDROID_USER_HOME="$PWD/toolchain/android-home"
cd readium-probe
../toolchain/gradle-9.7.0/bin/gradle :app:assembleDebug \
  :app:testDebugUnitTest --tests '*QuietCanvasRuntimeTest' \
  --tests '*SegmentLookaheadRuntimeTest' --tests '*ViewportProbeGeometryTest' \
  --tests '*NarrationContinuityRuntimeTest'
```
If framework fixtures are missing, inspect `fetch-robolectric-37.sh` and other fetch scripts. Do not confuse Robolectric/Chromium with a real phone. The host geometry script requires Chromium/headless shell and pinned Readium CSS (see script). Build outputs and signing keys must stay outside a shareable source tree.

## Acceptance gates independently demonstrate, not merely assert

- Start reading on a selected *actual visible* word or sentence after a silent swipe or vertical scroll, independently comparing rendered text and real audible speech. Cold and already-warmed starts measured separately: target <=3 s until audible first word; push for sub-second repeat starts. No silently using old location. Test forward/back and mid-long-paragraph, inline markup, duplicate phrases, chapter boundaries and reflow.
- Automatic page advances at the actual heard boundary (<=750 ms in previous diagnostic, improve if possible); manual page-forward/back while active/paused resumes at new page without stale output. Target manual seek faster than 8 s (8 s is already unpleasant); no wrong words, mode shifts or content jumps.
- Continuous natural speech: capture the rendered audio, assess actual audible gaps/underruns and intonation across paragraphs/clips/chapter boundaries, not merely state transitions. Measure first audio, real-time factor, resource contention, buffered duration, seek cancellation and long sessions. Explain what hardware evidence is missing.
- Mode switch never changes selected location or reading surface unexpectedly. Reader fills >=90% of safe viewport, controls one compact row/transient. All controls functional, quick and accessible; realistic Pixel dimensions/night mode/gesture insets.
- Core e-reader baseline: import a new EPUB, handle duplicates, open library/contents from reader, select chapters, read and search, bookmark and resume, navigation after reopen, recover from device/process death, preserve user books. No network required for ordinary reading/narration. Existing reader installs/data must be preserved. Release identity/signing and upgrade path should be explicitly reviewed.

## Key questions for reviewer

1. Is the Readium TTS navigator the appropriate owner of semantic position and transport, or does layering independent speaking, visual, and persisted cursors create irreducible races? Can the implementation be dramatically simpler (one state machine, one owner)?
2. What is the fastest reliable local TTS path with adequate voice quality? Is the aligner on the synchronous critical path unnecessarily? Can generation happen with lookahead, stable context/prosody, and actual aligned playback while canceling stale clips cheaply? If local engines cannot meet latency, recommend a transparent trade-off, not a fake pass.
3. Is the viewport-to-source mapping robust for real EPUBs, vertical and paged modes, CSS layout, inline tags, hyphenation, duplicate passages, different fonts, and chapter changes? Where are stale locators still used? Examine the independent oracle for circular assumptions.
4. Does the UI achieve the intended calm reading experience? Challenge the 48dp toolbar, hierarchy, menus, back stack and discoverability from the owner's perspective.
5. What would you cut, rewrite, or replace with existing components rather than keep patching? Identify technical debt plus an incremental path that does not jeopardize user data.
6. Provide ranked, actionable findings with file/function references, proposed changes and the exact end-to-end verification. Explicitly note if a test or realistic device cannot be run.

**Requested output:** A frank independent review, not a generic prose endorsement. Mark blockers P0/P1/P2, point to root causes with evidence, propose a coherent architecture or patch sequence, and define a realistic physical-device test plan. If source or runtime facts disagree with this handoff, trust the source/observations and report the discrepancy.
