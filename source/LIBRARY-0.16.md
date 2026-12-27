# Quiet Read 0.16: library fundamentals and short audio safety
This source checkpoint targets the current Pixel running Android 17, not a delivered APK or physical acceptance.

Library:
- An always-available native Library search field filters local metadata by title and authors. Diacritics and letter case are normalized only for lookup; the published author's name is shown unchanged. Edition hash, never title or author, identifies a book.
- Authored cover raster images are decoded from admitted local EPUB resources only. Reject external hrefs and unsupported media; cap compressed source bytes to 8 MiB, validate image bounds, downsample to at most 320 pixels on the longest side, release resource, retain at most 48 thumbnail cache entries. Missing or invalid art falls back to a text row rather than breaking the library. No network, fabricated covers or external model.
- Opening an edition records its recent-read order locally. The Continue reading control includes the active title and actual saved percentage where available, and can reopen the last selected edition after process restart. Local positions and known stored percentage appear wherever available; no fake page counts or unknown progress guesses. The synthetic sample is placed after actual imported books.
- Metadata jobs are progressive, cancellable, and do not select or change the book or journal. Stable native row identity and scroll preservation prevent repeated cover updates from changing targets underneath a reader.
- Existing picker tested through actual MainActivity ActivityResult callback and real imported EPUB stored byte-for-byte, rather than a fabricated button screenshot.
- Still open: library folder/collection views, persistent cover cache and large-library virtualization, safe hide/remove/restore with explicit confirmation, share/open EPUB intents, all annotations and audio settings; the real device still needs checking.

Short narration:
- Android streaming AudioTrack can require a startup threshold equal to the buffer. Short clips cannot ever fill that buffer. If the threshold exceeds actual clip frames, ask Android for a lower value and verify both setter's result and the reread threshold. Recheck before any real frames have played because the output sink can change the threshold.
- A device refusing an attainable startup threshold now gets a specific error; no padding or invented completed playback evidence. Existing stall deadline/partial-write and playback-head checks remain. Deterministic fake threshold tests do not replace listening to audio on actual Android 17.
- Physical acceptance must include a very short phrase and a longer spoken passage; independently confirm actual sound, no start hang, pause/resume/focus, and exact text return.
