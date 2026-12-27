# 0.65: fix the first three before the Pixel test

Found by reviewing `review-fixes-0.65` at `8989ce1`. The tests in `PauseRouteTest.kt` on this branch fail today and should pass when each bug is fixed. `rebuiltRouteResumesMidPassage` is a control and already passes.

Please work only in the files listed here. `claude/return-0.66` has changed `MainActivity.kt`, `NanoReadingLink.kt`, `BookmarkPlace.kt` and one line of `FixtureStore.kt`.

## 1. An ordinary pause tears down narration
- **Where:** `NarrationService.pauseNow()` and the `!it.playWhenReady` branch of the playback collector. Both call `finishSession(...)`. Introduced in `3aa11a3`; 0.64 kept the navigator.
- **Effect:** the sleep timer is cancelled (reproduced). The media session is released and the service stops itself, so lock-screen and headset Play should have nothing to resume (from reading the code, not run on a phone). Each resume reopens and re-hashes the EPUB.
- **Why the suite missed it:** `c_pauseThenPlayThroughRealReadiumNavigator` calls `nav.pause()` directly. The app never does.
- **Suggested fix:** pause with `releaseFocus(); voice?.pause(); releaseWake()` and set the phase to `PAUSED`, as 0.64 did. Keep the route, cursor ticket, session and timer. Keep full teardown for stop, seek, focus loss and errors. The engine's `heardResume` then does the job it was written for.
- **Also add:** a test that pauses and plays through a real `MediaController`.
- **Test:** `ordinaryPauseKeepsSleepTimerAndService`

## 2. Play after Pause can be silent
- **Where:** `PageSpeechMatch.find` with the boundary built by `NarrationService.resumeBoundary`.
- **Effect:** pausing in the first highlighted words of a second or later passage in a long paragraph means Play finds nothing. It scans ahead silently and then stops. 15 of 954 sampled pause points in *Pride and Prejudice* and *Sherlock Holmes*.
- **Cause:** `SpokenAnchor.leading` leaves `after` empty for a short highlight. The quote sits at offset 0, so there is no prefix to compare either. `ctx.available` is false and the match is refused.
- **Suggested fix:** when a route must be rebuilt, resume from the saved utterance text and character offset. Do not weaken the check that rejects contradictory duplicates.
- **Test:** `rebuiltRouteResumesAtTheStartOfALaterPassage`

## 3. The replay cache is always empty
- **Where:** `ContextAudioCache.put` returns early when `clip.marks.isEmpty()`. Since `923b68d`, marks arrive after `put` is called.
- **Effect:** going back or resuming synthesizes the same speech again.
- **Suggested fix:** accept clips without marks. When a cached clip is reused and still has none, submit it for alignment again, because a cancelled request never publishes its marks. Allow for the marks in the size count.
- **Test:** `replayCacheKeepsAudioWhoseMarksArriveLater`

## 4. A test can hang forever
- **Where:** `BookAdoptionRuntimeTest`, when it runs after `AppearanceRuntimeTest` in the same process. Seen once in two completed-startup repeats on 0.65 of `AndroidAudioStreamRuntimeTest`, `AppearanceRuntimeTest`, `BookAdoptionRuntimeTest`.
- **Effect:** the test run never ends. The main thread waits in `runBlocking` while the background workers are idle.
- **Likely cause (not confirmed):** a coroutine from the earlier test's activity still holds one of the shared `FixtureStore` locks.
- **Workaround:** run with `forkEvery = 1`. Give the blocking test a timeout either way.

## Then, on the Pixel
Check by ear and eye: time from Listen to the first word; pause and resume from the app, lock screen and headset; ten minutes of automatic page turns in English and in Spanish. Spanish is the largest unknown: an earlier host check with a close copy of the alignment model found word timings for only 24-49% of Spanish words.
