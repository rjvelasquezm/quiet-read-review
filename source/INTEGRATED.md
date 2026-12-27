# Quiet Read integrated original-book lab (0.2)
This private isolated Android engineering fixture is not Quiet Read production, and does not
open or migrate the installed user's books. It joins the prior Readium EPUB visual candidate
with actual direct in-process Sherpa/Supertonic neural synthesis for English and Spanish. No
Android system TTS fallback or cloud text transfer. It is foreground-only. Screen-off service,
lock-screen controls, genuine device testing, actual book import, and production migration
are not complete. Use the existing app until acceptance is proven.

## What is implemented
- Readium 3.4.0 visual and TTS navigators share the same immutable original EPUB, not a flattened
  copy; full EPUB visual functionality remains to be validated on a physical phone.
- Readium TtsEngineProvider with worker-confined JNI engine, main-confined playback queue,
  static AudioTrack, nonzero playback-head-driven start/range callbacks, bounded synthesis
  phrases with original UTF-16 indices, no fabricated per-word alignment. Playback speed range
  0.7–1.6x (fixture UI does not yet expose it); default is 1.0. No unsupported-language fallback.
- Read, read + listen, and listen modes. Switching immersion to listen keeps the same stream;
  silent reading stops audio and goes to the last confirmed auditory location. Touching the
  reader detaches automatic follow from audio without changing audible position, Follow
  explicitly rejoins. This is sentence/phrase-level synchronization, NOT word-level.
- Full Readium locator JSON is persisted in the existing two-slot checksummed journal,
  keyed by SHA256 of exact original EPUB. Bookmarks preserve independent immutable
  locators; selecting a bookmark moves the current location without modifying the bookmark.
  Damaged snapshots are kept unchanged; a recovered previous position is displayed read-only.
  On restart, open in silent reader at saved location, never autoplay.
- 74 host checks for source range segmentation; prior reducer/journal 42 host assertions.
- Build with pinned official public inputs: run restore-integrated-build.sh in this folder.
  Source checkpoint avoids binary model distribution and does not include signing secrets, cache,
  generated APK, downloaded third-party libraries, local.properties or user data. Lab APK signed
  with a disposable Android debug signer; separate app/package from production. No device actions.

## Remaining acceptance gaps
The three modes and journal are compiled, not run on Android. The model setting entered here is
speaker 0, 8 inference steps; exact equivalence with the user's preferred earlier audio samples
must be checked by audition, not assumed. Pause/resume currently replays utterance, not exact
intra-phrase offset. Full picture/table/math/footnote EPUB rendering, offsets/reflow,
selection, bilingual and number fidelity, on-device generation latency, battery and thermal,
audio focus/route and screen-off tests remain. No background MediaSessionService yet.
Need verify focus handling of Readium adapter on target API; avoid dual focus ownership.
Resolve model weight license and lineage before any production distribution.
