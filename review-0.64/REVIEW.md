# Quiet Read 0.64: independent review

Reviewed at commit `24d4aea`. No production source was changed.

## Verdict

**Do not give 0.64 to the owner yet.** It fixes one real cause of "starts in a random place" (the stale `progression=1.0`). Four faults the owner will hit in ordinary use remain:

1. Pause then Play goes back to the start of the passage.
2. Read-along can stop turning pages, and does not catch up.
3. Every start waits for a long clip *and* a speech-recognition pass over it.
4. Listen fails outright on some ordinary pages, such as chapter headings with a line break.

The first two come from the same design problem: Readium's TTS navigator, the engine, the service and the activity each hold their own position, and they are reconciled by matching text. Patch the four faults first, then replace the narration transport with one owner (see "Architecture"). Keep Readium for parsing and rendering.

## How this was checked

| Label | Meaning |
|---|---|
| **Reproduced** | Ran the unmodified 0.64 classes with real Readium 3.4.0 (Robolectric API 37 or Chromium) |
| **Measured** | Ran the bundled Supertonic model with the app's settings on an x86 host, 2 threads |
| **Code** | Follows from reading the source; not executed |
| **Hypothesis** | Plausible; needs the phone |

The app builds with the pinned toolchain, and the 40 focused tests pass as the README says. They do not cover the faults below.

**Not tested:** a physical Pixel, audible output, real WebView layout inside the app, touch, battery and heat. Host seconds are not Pixel seconds; use the ratios. The alignment model is a public export of the same Whisper Tiny model with the same token file, but its weights do not match your pinned hashes. Repeat the mark-coverage test with your own files.

## P0: blockers

### P0-1. Pause then Play repeats old text (reproduced)

Narration began at character 202, the first word on the page. After Pause and Play, the next words heard were from **character 0**.

- **Cause:** Readium's `TtsPlayer` clears the range on pause and speaks the whole current utterance again. `NarrationPassageTokenizer.kt:27` makes utterances of up to 6 sentences or 1,200 characters, so the repeat can last over a minute. The page-start offset is used once and then dropped (`LocalNeuralEngine.kt:157`).
- **Also affected (code):** audio-focus loss, unplugged headphones, the sleep timer and voice-setting changes. They restart through `NarrationService.kt:330-333` with no offset inside the paragraph.
- **Fix:** on pause, keep the last heard word's offset. On play, seek to it. If a pause is short, pause the `AudioTrack` and keep its buffer instead of destroying it.

### P0-2. Read-along gets stuck and cannot catch up (reproduced)

In the real `MainActivity`, with page 3 visible:

| Audio position | Action taken |
|---|---|
| Exact first word of page 4 | Turns the page |
| Middle of page 4 (boundary word had no timing mark) | **Nothing** |
| First word of page 5 | **Nothing** |
| Ten pages later | **Nothing** |
| Ten pages later, page cache empty (control) | Goes to the audio |

- **Cause:** `MainActivity.kt:2640-2643` treats "I know where the next page starts" as "the audio is on this page". Only an event starting exactly on the next page's first word can turn it.
- **When it happens:** whenever that one word has no mark. It also applies after listening with the screen locked, or in Listen only, then returning within the same chapter (code; the state was simulated). "Follow audio" runs the same check, so it does not help.
- **How often (measured):**

| Text | Words with a usable mark | Clips with no marks |
|---|---|---|
| English, Sherlock Holmes | 529 of 633 (84%) | 3 of 22 |
| Spanish, 8 modern sentences | 61 of 124 (49%) | 4 of 8 |
| Spanish, *Don Quijote* | 120 of 499 (24%) | 9 of 12 |

  At 84% per boundary, about one page turn in six would be missed. These are small samples with one voice. Spanish read-along looks unusable as designed.
- **Fix:** decide by position, not by event. Ask the WebView whether the heard word is on screen; if it is not, go to it. Run the same check on return to the screen and on mode change.

### P0-3. Starting is slow by construction (measured)

| Clip length | Audio | Synthesis | Alignment | Wait before sound |
|---|---|---|---|---|
| 54 chars | 2.8 s | 1.07 s | 0.27 s | 1.34 s |
| 100 chars | 5.6 s | 1.68 s | 0.49 s | 2.17 s |
| 294 chars (typical first clip) | 17.9 s | 3.63 s | 1.54 s | **5.17 s** |

- **The aligner is on the critical path, unnecessarily.** `SupertonicNarrator.java:55-62` runs Whisper over the whole clip before returning any audio. It is about 30% of the wait.
- **The first clip is too long.** `LocalNeuralEngine.kt:160` asks for up to 300 characters.
- **Cancelling does not stop work.** The model only checks for cancellation after a whole clip. A cancelled 4.00 s job still took 3.85 s, and the new request waits behind it on the single worker. This probably explains the 0.61 phone result of 18.1 s for a swipe whose own generation took 3.8 s (hypothesis).
- **Every start and page swipe reopens the book** (code): `startFrom` hashes and parses the full EPUB again (`FixtureStore.kt:120`).
- **Fix:**
  1. Make the first clip one sentence or clause of about 60-100 characters, then use longer clips.
  2. Play before aligning.
  3. Keep the publication open for the session.
  4. Keep clips short enough that a stale one finishes quickly.

  On this host, steps 1 and 2 cut the wait from 5.17 s to 1.68 s or less. The trade-off is slightly less context for the first clip's intonation; the owner should judge that by ear.

### P0-4. Listen fails on ordinary pages (reproduced)

| First thing on the page | Result |
|---|---|
| Heading `Chapter One<br/>The Boy at the Gate` | Error |
| Verse with a short first line | Error |
| Scene break `* * *` | Error |
| Paragraph opening with a foreign-language word | Error |
| Image only | "Could not locate the visible text", on every retry |
| Drop cap | Works |

- **Cause:** the page script joins text across `<br/>` ("Chapter OneThe Boy at", `PageNarrationAnchor.kt:158-165`), while Readium splits there. The engine then skips 32 passages and reports an error (`LocalNeuralEngine.kt:149-155`).
- **Related Readium behaviour:** when the first block of a chapter contains `<br/>`, Readium 3.4.0 starts at its *second* line, so fixing the matcher alone would drop "Chapter One".
- **Fix:** skip targets with no letters or digits, break quotes at `<br/>` and language changes, and move to the next readable text when a page has none. Long term, use offsets instead of quotes.

## P1: fix before a pilot

| # | Finding | Evidence | Fix |
|---|---|---|---|
| P1-1 | **Repeated phrases start in the wrong place.** A single match in an earlier passage is accepted without checking its context (`PageNarrationAnchor.kt:50-51`). The test asked for the second "He said nothing more" and got the first. | Reproduced | Always check context; then use offsets |
| P1-2 | **A gap can follow a quick start.** Clips are cut from the paragraph start, so a page starting near a clip's end gets a tiny first clip ("aloud to nobody."). The next clip is only requested once it plays (`LocalNeuralEngine.kt:160`, `:439`). | Clip split reproduced; gap is code | Cut clips from the start word |
| P1-3 | **Dialogue will stutter.** Look-ahead covers one following passage, first clip only. "Yes." took 0.73 s to prepare for 0.8 s of audio. | Measured; audible gap is a hypothesis | Buffer by seconds across paragraphs |
| P1-4 | **A page swipe cancels the sleep timer** without telling the user (`NarrationService.kt:452`). | Reproduced | Keep the timer outside voice teardown |
| P1-5 | **A swipe can start audio.** After a failed Listen, the next swipe starts narration (`MainActivity.kt:2573-2578`). | Reproduced | Return to silent mode on failure |
| P1-6 | **Audio is fed from the UI thread** every 10 ms with about 1 s of buffer (`LocalNeuralEngine.kt:433`). Page layout can starve it. | Hypothesis | Dedicated audio thread |
| P1-7 | **Every build is a new app.** The package name contains the version, and backup is off, so books and positions stay behind. The stable variant still says `0.58-preflight`. | Code | One permanent package and key; test an upgrade |

## P2: reading experience

- **The compact row is the right direction.** It keeps the page still when Listen starts. The overflow menu does not work: at least 25 flat entries in silent reading, mixing bookmarks with AI settings, memory and export.
- **Useful controls are now unreachable except through that menu.** `expanded=false` (`MainActivity.kt:2293`) permanently hides search next/previous, return to previous place, follow audio and the sleep timer.
- **Waiting is almost invisible.** "Preparing offline narration…" is deliberately hidden (`:339`, `:2311`); only the button changes to "Starting".
- **"Previous/Next sentence" moves a whole passage**, up to six sentences.
- **Back shows a confirmation dialog** although the position is saved. Remove it.

Suggested layout: tap the page centre to show or hide controls. Bottom row: Contents, Listen/Pause, Aa, More. Keep Library on Back and in More. Limit More to about seven items: Find, Bookmark, Bookmarks & notes, Listen only, Voice & speed, Sleep timer, Book tools. Show Return and Follow audio as temporary chips only when they apply.

## Is the on-device test independent?

Only partly.

- The "independent" page check in `NativeScenarioActivity.kt:125-141` is the same algorithm as production, and results are compared with production's own matcher (`:122`). Both would make the same `<br/>` mistake.
- "First audible range" is not evidence of what was spoken. The engine can report the offset it was asked for before using any timing mark (`LocalNeuralEngine.kt:412-415`).
- `PhysicalNarrationAcceptanceTest.kt:104` checks only that audio and page are in the same chapter, and `:110` never checks *where* playback resumed. P0-1 and P0-2 would both pass.
- The fixture has none of the markup that fails above.

## Architecture

**One owner, one cursor.** A `ReadingSession` in the service owns the position as `(chapter, block, character offset)`. Everything else reads it or sends it a command.

```
Chapter index  (built once per chapter from Readium's parsed HTML: sentences + offsets)
      |
ReadingSession: cursor + Idle | Preparing | Playing | Paused | Failed
      |                                   |
Clip queue (from cursor, crosses          Reader view (shows the cursor;
paragraphs, 20-30 s ahead)                swipes send a new cursor)
      |
Audio thread -> frames played -> cursor
```

- **Replace** Readium's `TtsNavigator`, the 32-passage skip, quote matching and page-boundary events. Expose playback with a Media3 `SimpleBasePlayer`.
- **Keep** Readium's parser and EPUB view, Supertonic, the PCM pump, the audio-focus code, the journal and the book store. Book files and saved positions need no migration.
- **Drop the aligner, or run it after playback starts.** A simple length-and-punctuation estimate agreed with the aligner to a median of 0.18 s, and within 0.75 s for 97% of 739 words (English, one voice, and only clips the aligner could read). Sentence-sized clips would also reset any drift.

### Answers to your six questions

1. **Is Readium's TTS navigator the right owner?** No. It has no position inside an utterance, which is the thing this app needs most.
2. **Fastest adequate voice path?** Keep Supertonic, with a short first clip, playback before alignment, and a buffer measured in seconds. Fewer model steps (5 instead of 8) saved about 25-40% on most clip lengths; compare by ear first. If the phone still misses 3 s, offer a faster installed voice openly.
3. **Is page-to-text mapping robust?** It works for plain paragraphs. It fails for the P0-4 and P1-1 cases.
4. **Is the UI calm?** The page is; the menu is not.
5. **What to cut?** The TTS navigator, synchronous alignment, and from the reader: both AI entries, narration memory, remembered passages and reading entrance.
6. **Ranked findings and checks?** Above and below.

## Patch order

1. **0.65, small patches:** P0-1, P0-2, P0-4, P1-1, P1-4, P1-5. Turn the included reproductions into failing tests first.
2. **0.66, latency:** short first clip, play before aligning, publication kept open, P1-2.
3. **0.67, one owner:** `ReadingSession`, buffered queue and audio thread, behind a debug switch until it beats 0.66 on the same tests.
4. **0.68, reader UI and release identity:** new controls, permanent package and signing key.

## Phone acceptance plan

Record the phone's **audio output** and screen together. Transcribe the recording on a computer and compare it with the EPUB text. That is the independent check; app logs are not.

Use a synthetic book with line-break headings, verse, scene breaks, repeated phrases, one-word dialogue, a full-page image, long paragraphs, and English and Spanish chapters.

| Test | Pass |
|---|---|
| Listen from 20 varied pages, cold and warm | First spoken word is the first readable word on screen, 20 of 20; at most 3 s warm; cold reported separately |
| Pause 2 s, 1 min and 10 min, then Play | Resumes within one sentence of the last heard word; never earlier than the visible page |
| 30 automatic page turns, each language | 30 of 30, within 750 ms |
| Lock the screen for 10 min, then unlock | Correct page within 1 s |
| Listen only for 5 min, then Read + listen | Correct page within 1 s |
| 10 swipes while playing, 10 while paused | New page spoken within 3 s; no old audio; paused stays silent |
| 5 min of short dialogue | No unplanned silence over 400 ms |
| 60 min continuous | No underruns or stalls; record synthesis speed and temperature |
| Call, unplugged headphones, sleep timer, killed app | Same position; no surprise audio |
| Upgrade over the previous build | Books, positions and bookmarks intact |

With limited Test Lab runs, combine the first six rows in one session.

## Reproducing this

See `repro/`. Copy the two Kotlin tests into `app/src/test/java/com/quietpixel/readiumlab/` and `review-cases.json` into `app/src/test/resources/`. Apply `follow-log-line.patch`, which adds one log line, then run `:app:testDebugUnitTest --tests '*Review*' -i` and look for `REVIEW`. The tests print behaviour rather than assert it. The `host-bench/` scripts and logs show how the measurements were made; their paths need editing.
