# Quiet Read 0.65 — independent review implementation & verification
**Status: code-level remediation completed; local framework/host verification passed. Not a production or physical-device acceptance.**

Applied the five prioritized findings supplied by the owner on December 27. The referenced `REVIEW_0.64.md` was not present in the public repository or saved project files; this report follows the detailed priorities actually supplied, rather than inventing additional review findings. The 0.64 public snapshot is unchanged. The five commits below are in the isolated source worktree.

## Five focused commits

### 1. P0 — `23c340c`: decouple Whisper timing from audio startup
- Supertonic produces PCM independently of alignment. The timing model is a separate bounded, low-priority worker. Its results are applied to the exact generated clip asynchronously; no synchronous Whisper recognition/warmup lies before first audio.
- Speculative warmup loads **only** TTS weights. It has a cancellation token, and pending work is canceled on pause, seek and disposal. An in-flight native JNI initializer or decoder is not forcibly interrupted (doing that would be unsafe); stale outcomes cannot drive playback, and resource release is serialized on its owning thread.
- The deterministic blocked-decoder test proves the engine can create/play fresh PCM and switch requests while alignment is deliberately blocked. Other tests exercise rapid canceled prewarm/seek, cancellation, and teardown. This does not measure the real device's cold initialization latency.
- Exact files: `AsyncSpeechAlignment.kt`, `SupertonicNarrator.java`, `LocalSpeechAligner.java`, `LocalNeuralEngine.kt`, `NarrationService.kt`, `AsyncSpeechAlignmentTest.kt`, `SegmentLookaheadRuntimeTest.kt`, `SerializedNarrationResourceTest.kt`.

### 2. P1 — `951fc95`: one canonical position owner
- The per-book persisted cursor has an exclusive narration-route lease. Old same-book route callbacks cannot overwrite newly selected positions, and stale visual callbacks cannot write while narration owns the cursor. The service's anchor tracks the selected location until playback reports the actual range; the visible locator is an observation, not a competing saved cursor.
- Pause and explicit seek invalidate the route, preserving a source-anchored restart and avoiding stale TTS navigator callbacks. A visual reading-mode handoff is fenced against a later user movement or book switch.
- The actual FixtureStore regression checks stale visual callbacks, late old-route writes, new route ownership, old teardown, and return to silent reading.
- Exact files: `CursorAuthority.kt`, `FixtureStore.kt`, `MainActivity.kt`, `NarrationService.kt`, `CursorAuthorityRuntimeTest.kt`.

### 3. P1 — `f6aee18`: long-chapter and note-safe viewport mapping
- Removed fixed chapter-prefix scanning ceilings in favor of geometry-pruned long-node chunks, exact UTF-16 offsets across inline formatting, explicit note boundaries, and stricter contextual matching for repeats.
- Replaced the former 32-utterance search limit with bounded cumulative source/time limits rather than silently speaking the wrong prefix.
- Verified six paginated and five scrolling cases; 6,200 preceding paragraphs; a 21,035-word prefix in a single node; explicit EPUB/ARIA note boundaries and split inline words. An actual Readium 3.4 synthetic iterator test validates late block selection and long offset matching. A new engine regression skips 80 earlier utterances without producing audio, then starts at the selected phrase.
- Exact files: `PageNarrationAnchor.kt`, `LocalNeuralEngine.kt`, `verify-page-probe-host.py`, `PageSpeechMatchRegressionTest.kt`, `PageSpeechProbeRuntimeTest.kt`, `SegmentLookaheadRuntimeTest.kt`.

### 4. P1 — `4c27f79`: nonblocking output and real digital-playback diagnostics
- Cold Android AudioTrack creation no longer blocks the UI/transport owner or synthesis worker. Cancellation before or during initialization discards stale output; separate posted completion reclaims a track even if ordinary engine callbacks have been cleared during teardown. Writes remain nonblocking; old playback pauses immediately, release is off the owner thread.
- Test-only PCM tap is restricted to the exact packaged synthetic fixture SHA, wraps real Android AudioTrack, records bounded head-confirmed nonzero digital evidence and WAV excerpts, not imported books or other apps. A first fresh stream must match the initial requested source; pause/seek/teardown must reach quiescence. The diagnostic distinguishes digital output and metadata from audible speaker evidence and always sets `acousticVerified=false`, `releaseAcceptance=false`.
- Deterministic tests reject silent or unplayed queued samples, stale stream associations, cancellation before track creation, and the race where a track is created but not adopted before teardown.
- Exact files: `LocalPcmOutput.kt`, `LocalNeuralEngine.kt`, `NativeScenarioActivity.kt`, `DiagnosticPcmCapture.kt`, `PhysicalNarrationAcceptanceTest.kt`, `DiagnosticPcmCaptureTest.kt`, `SegmentLookaheadRuntimeTest.kt`, `readium-probe/app/build.gradle` (new isolated loop65 debug identity).

### 5. P2 — `f7c2716`: archive hardening and lifecycle/appearance
- ZIP local mimetype and payload validation, ambiguous archive paths, nonempty directory entries, namespace-aware OPF manifest/spine structure, duplicate IDs, fallback cycles, XML-base ambiguity, media-type parameter handling. Old cached admission receipts cannot bypass the new v3 checks. No existing user book files are modified.
- A new touch/context/lifecycle event cancels a pending appearance reflow; the old visual anchor cannot overwrite the selected location. Night mode preserves the actual Readium DARK theme and authored layout, with native chrome black/white contrast. Multi-touch is not treated as a new manual seek.
- Updated two stale safe-area assertions from the earlier multi-bar design so they test the actual 48dp native row, hidden old chrome, and *more stringent* available reader-area and inset requirements.
- Exact files: `EpubArchive.java`, `MainActivity.kt`, `integration-tests/EpubArchiveTest.java`, `security-lab/AdmissionStampChecks.java`, `PassiveResourceRuntimeTest.kt`, `AppearanceRuntimeTest.kt`, `SafeAreaRuntimeTest.kt`.

## Verification — actual results
| Check | Result |
|---|---|
| Final `app:testDebugUnitTest` (Robolectric Android 17 + JVM, synthetic and pinned public-domain corpus) | **216/216**, 68 suites, 0 failures/errors/skips |
| `planbridge:testDebugUnitTest` | **3/3**, 1 suite, 0 failures/errors/skips |
| `app:assembleDebug` and `app:assembleDebugAndroidTest` | **PASS**, final build success |
| Host archive importer and admission tests | **99/99** |
| Host passive-resource policy | **38/38** |
| Admission receipt v3 / upgrade checks | **10/10** |
| Host actual Readium CSS/Chromium geometry | **PASS**, 6 paginated, 5 vertical-scroll, long-node, long-chapter, inline note/ref and split-word cases |
| Debug APK signature, ZIP alignment, target API 37, ARM64, independent identity and no INTERNET permission | **PASS** |
| Physical Pixel 11 / Android 17, actual acoustic evaluation | **NOT RUN** — daily free physical quota exhausted. Diagnostic APK and instrumentation APK built for the next authorized test. |

Initial integrated compile caught a missing diagnostic hook and nullable-clip expression, both corrected. The initial complete suite was 212/214 (two contradictory legacy upper/audio toolbar visibility tests); those assertions were reconciled with the one-row layout, while retaining safe-area and accessibility checks. The final full suite, including a late output-adoption teardown regression, passed as above. All six external fixture hashes and the three alignment model file hashes were verified. The five-commit cleanup preserved the exact tested source tree SHA `360a19ed79985773253bc0ecefdf31e01689d179`.

Final command:
```sh
gradle --offline :app:assembleDebug :app:assembleDebugAndroidTest \
  :app:testDebugUnitTest :planbridge:testDebugUnitTest
```

## Remaining P1 / P2 before release
1. **Physical P1 gate remains mandatory.** Measure real Pixel cold/warm first audible word, actual post-swipe phrase, automated/manual and paused turn latency, continuous natural prosody, and unchanged content area. The test lab digital PCM excerpts allow independent listening/transcription and can reject stale/muted digital samples, but speaker/route audibility and real intonation require synchronized external recording or controlled listening. Green metadata alone is not acceptance. No production APK is represented as ready.
2. Alignment is now nonblocking, but late optional timing results can still cause coarse highlighting or a delayed page boundary; the async queue intentionally does not fabricate missing word times or block audio. Verify this at physical speed, tune if necessary, and independently test visual and acoustic timing. Native model construction/decode cannot be forcibly interrupted; use cancellation fencing, not unsafe JNI termination.
3. The canonical writer is centralized; the actual EPUB visual locator and audible-range evidence remain separate observations. Large Activity/service responsibilities and more complex real EPUBs (mixed markup/language, repeated phrases, extremely long text, unusual layouts) still merit stress review. Exact matching fails closed, rather than guessing, when source context cannot be established in bounded time.
4. AudioTrack initialization/release now occur away from the UI; actual native pause/play and threshold responsiveness and long-session resource use still require physical measurement. TTS warmup and optional alignment CPU contention require the same hardware test.
5. Security P2: admission remains a conservative filter, not proof of a secure WebView sandbox. Comprehensive local-header/central-directory reconciliation for every ZIP member, XML depth/element budgets, and native WebView isolation deserve additional verification. Conservative v3 admission may reject unusual EPUB structures (no deleting/overwriting books).
6. Durable owner-controlled production signing/update continuity, physical insets and night-mode WebView rendering, and all-user accessibility are not established. Maintain separate lab package until genuine acceptance.

The next physical test must run against the exact isolated `com.quietpixel.reader.loop65` diagnostic, bundled synthetic fixture only, strictly within the existing free Firebase project, once quota is verified. Report digital playback and actual acoustic verification separately. Do not send an unproven pilot or overwrite the 0.64 reviewer baseline.
