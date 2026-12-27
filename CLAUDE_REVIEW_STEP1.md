# Quiet Read Lab 0.65 — Claude independent review, patch order step 1

Scope: only the six small-patch findings in [Claude's independent review of 0.64](https://github.com/rjvelasquezm/quiet-read-review/blob/claude/review-0.64/review-0.64/REVIEW.md), applied on top of the already-reviewed five-commit 0.65 source. Preserve the previous fixes, including async Whisper alignment and teardown fencing. No 0.66 latency project, 0.67 transport rewrite, 0.68 UI redesign, package/signing changes, or new product features.

## Red first
The original print-only `ReviewFindingsTest.kt` and `ReviewFollowTest.kt` were adapted into actual JUnit assertions using real Readium 3.4, actual MainActivity, synthetic EPUBs and independently character-offset-encoded fake PCM. The original review fixtures and exact quotes were retained or corrected to first readable runs (host geometry assertions verify the same cases). No production file was modified until the original and current baseline test compilation snapshots were recorded.

- Original 0.64 (local baseline corresponding to public main): 1/13 pass, 12 fail; a pause at offset 258 resumed at 0; exact heading/verse opening lines were lost, duplicated phrase selected earlier occurrence, skipped page boundary suppressed actual navigation, failed Listen armed a later swipe, sleep deadline cleared.
- Already-reviewed 0.65: 3/15 pass, 12 fail. Original cross-utterance duplicate already fixed, scene-break corrected target matched once selected, and paused same-book swipe already stayed silent. Still failed short contradictory context, missing first lines, frozen following, surprise playback, pause position, foreign inline word and deadline tests. Independent Chromium also caught punctuation-only scene-break viewport target.
- One language continuation assertion initially mistook the leading whitespace Readium legitimately emits on the second language run for a defect; trimStart was applied only to that assertion. The separate actual neural-engine request regression proved the real unsupported-language failure.
- First post-patch targeted run: 21/22 passed. The remaining timer test used a nonexistent fabricated book identity; it was strengthened to use a real imported, validated synthetic EPUB and a real source anchor, not relaxed. This stronger real-book test was rerun on original 0.64, and **failed with the same cleared timer** (900100 became null).
- First full suite: 235/236 app tests passed, including all 19 new Claude review tests. Existing bookmark test unexpectedly inherited the new timer fixture's persisted cursor; isolate the timer fixture with a valid unique ZIP comment so it cannot share the bookmark book identity. No bookmark assertion or production storage code changed.

## Small patches
1. P0-4 / P1-1 (`a42897f`): correct markup and duplicate anchoring. The visual locator keeps its CSS selector; a verified first authored multi-run block uses a separate transport locator beginning at the resource start, avoiding Readium's zero start-index sentinel. Break quotes by actual runs, skip punctuation-only/scene breaks, accept single-letter words without substring false positives, classify real stable empty vs unavailable/clipped geometry, and reject short contradictory context. The original duplicate case was already green, remains covered.
2. P0-1 / P1-4 (`04ea2c8`): exact confirmed heard-source resume instead of restarting utterance; deliberate navigation clears retained resume. The test independently encodes source-character offsets into the PCM presented to a fake output, so metadata alone cannot pass. The service preserves a monotonic sleep deadline across playing/paused page seek, blocks stale resume after timeout or explicit Stop, and carries the measured opening-block iterator identity when matching same book/selector. Unsupported inline French in a supported English/Spanish book goes through the installed book language voice, not cloud or silently skipped; this is approximate pronunciation, not French voice support. 
3. P0-2 / P1-5 (`a23e682`): cached next boundary no longer proves current word is visible. A missed alignment boundary requests actual audible locator; stale async probe cannot navigate after newer page/book/touch/lifecycle. Existing exact current/next boundary fast paths remain. Failed initial Listen returns to silent mode; swipe only follows a genuinely in-flight explicit start. Initial explicit Listen advances at most eight demonstrably empty pages and requires measured page movement, never guesses from unavailable geometry.

## Exact files
- `source/readium-probe/app/src/main/java/com/quietpixel/readiumlab/LocalNeuralEngine.kt`
- `source/readium-probe/app/src/main/java/com/quietpixel/readiumlab/NarrationService.kt`
- `source/readium-probe/app/src/main/java/com/quietpixel/readiumlab/MainActivity.kt`
- `source/readium-probe/app/src/main/java/com/quietpixel/readiumlab/PageNarrationAnchor.kt`
- `source/readium-probe/app/src/test/java/com/quietpixel/readiumlab/ReviewMarkupTest.kt`
- `source/readium-probe/app/src/test/java/com/quietpixel/readiumlab/ReviewFollowTest.kt`
- `source/readium-probe/app/src/test/java/com/quietpixel/readiumlab/ReviewTransportTest.kt`
- `source/readium-probe/app/src/test/java/com/quietpixel/readiumlab/ViewportProbeGeometryTest.kt`
- `source/readium-probe/app/src/test/resources/review-cases.json`
- `source/verify-page-probe-host.py`

## Verification
**Final full suite: 236/236 app tests across 71 suites plus 3/3 bridge tests = 239/239; zero failures, errors, or skips. All 19 Claude-review regressions pass.** Debug and instrumentation APK assembly succeeded. The previous bookmark test passes with independent fixture identity. Command: `gradle --offline :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :planbridge:testDebugUnitTest`.
Host archive/admission 99 assertions, passive-resource 38 checks, admission stamp 10 checks passed. Chromium real Readium CSS: six paginated and five scrolling fixtures, 6200 preceding paragraphs, 21035 prior words in one node, inline notes, split words, seven review cases (including scene break/image-only) passed, plus clipped versus empty classification and later multiline selector. Diagnostic APK identified as com.quietpixel.reader.loop65, Android 17/API37 ARM64, APK v2 signature and 16 KiB ZIP alignment verified, no INTERNET permission.

## Remaining limitations and deferred work
- Physical Pixel audio-output recording and screen synchronization **not run**. No release claim. The existing exact fixture-scoped digital PCM diagnostics are not physical acoustic proof. Measure first audible phrase vs externally observed visible word, 20/20 starts, <=3 s warm, automatic page turns <=750 ms, pause/seek/no surprise speech, natural continuous prosody, battery/heat and long-session stalls. Free Test Lab quota exhausted until verified reset.
- When the aligner has not supplied a word mark, only last genuinely observed source range can be retained; do not claim exact unknown word timing. Truly identical short runs without context, including identical media-session skips that bypass the explicit transport command, still need stronger source identity. Spanish missing marks and physical follow performance are unresolved until tested.
- Empty-page traversal and geometry catch-up tests prove actual navigation requests and measured host CSS, not live device rendering/timing.
- Claude step 2 (short first clip/publication reuse/P1-2; async alignment already addressed in prior 0.65), 3 (one owner transport, queue, audio thread, P1-3/P1-6), 4 (UI and durable package/signing P1-7/P2) explicitly deferred. No new features.

Final tested source tree: `c339bac286185dd5bb25fefec0e2f13d45b09309` (three focused incremental commits on the prior five).
