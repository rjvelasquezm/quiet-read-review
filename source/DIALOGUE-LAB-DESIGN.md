# Quiet Read 0.10: an optional thinking layer, not a quiz or a feed
The default reader still has no AI popups, mandatory summaries, scores, streaks, leaderboards,
engagement timers or notifications. Two new user-initiated local model actions, only after the
existing Android/AICore diagnostic disclosure and actual feature/capability check.
 
1. Related marks: lexical candidate retrieval remains purely local and conservative. The detail
   panel displays both the current exact source and earlier explicitly marked immutable source,
   including book/reading-order section and shared terms. A deliberate Compare offline tap asks
   Gemini Nano to say what may agree, differ, or lack enough context. At most 1,500 characters
   from each exact passage, no future sections, no other marks or book metadata sent. Strict
   output requires independent exact in-source quotations from BOTH and one bounded cautious
   connection statement. No assertion that similarity is a verified contradiction. One completed
   foreground request, one candidate, no tools, memory, session, cache or cloud fallback.
2. Reflect on passage: one optional open question about the selected or exact earlier excerpt,
   with source quote verified before it can be displayed. One question only, not an answer,
   no grading, no demand to respond. User can think silently, reread source or return to text.
   Optional typed reaction <=600 characters; only on a distinct explicit button may the local
   model offer one cautious thought in return, grounded in an exact passage quote. No scores
   or feedback on comprehension as a diagnostic claim. No prompt/response history saved.
 
Both use existing AICore API and live token budget (230 output tokens + 32 reserve), cancel
when leaving foreground, no automatic retry or provider fallback. Strict format limits and
exact source proof prevent uncited fabricated quotation but NOT erroneous or spoiler-prone
interpretation from model pretraining. Do not promise perfect quality. The user-facing labels
distinguish AI from author's text. Actual Pixel model speed/quality and native selection untested.
 
Appearance: use native platform alert layouts with explicit paper/white/night themes rather
than depending on OS theme; floating background and text/accent palette contrast checked
in JVM Android framework, not on physical screenshot. Native controls retain user font scale,
focus and safe-area behavior. Author notes/preceding extracts remain distinct serif text.

## Quiet memory and a neutral return entrance
Playback receipts are explicitly off by default. When enabled, record only an utterance
that was fully written and reached actual AudioTrack completion for the active session.
Require its exact, uniquely resolvable source in the corresponding paragraph. A receipt
means the device played it, not that a human heard or understood it. Separate clear/disable
invalidates queued receipts. Never silently evict explicit reader marks. No telemetry.
Earlier remembered context shows only verified same-edition excerpts ending at or before
the current anchor. Optional offline recap presents one short sentence per source with
an independently checked exact quotation. Extractive context remains usable without AI.

A user-initiated home-screen shortcut or widget says only "Continue reading"; no book,
quote, or location is exposed on the launcher. No polling, lockscreen content, autoplay
or background inference. Launcher pin acceptance is not guaranteed; the existing app
entry is the fallback.

Every asynchronous reasoning action carries the current edition, navigation identity,
visible/audible locator, mode, and epoch. Actual navigation, rewind, mode and appearance
changes, and leaving the foreground invalidate unfinished context. The selected source
must still correspond to the same location before any model call or final display.
The exact preceding source is checked to be earlier than the current source position.
This is source isolation, not a guarantee against model prior knowledge.
