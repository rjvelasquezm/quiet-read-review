# Quiet Read single controlled Pixel pilot — not a release or install authorization

Use the latest matched lab set and obtain the owner's approval for installation and for any network
or account action. Never overwrite production reader, change Quiet Home rules, root, enroll a
device, alter SIM or reset anything. If a lab package is already installed with different signing
certificate, stop and report; do not uninstall, clear data, or replace it. Inspect package names
and signing certificate first; the reader and optional AI Link must have the SAME cert and the
same expected package IDs. Companion is optional and invisible in launcher; install it first only
if the user authorizes connected ChatGPT testing. Old 0.7 and 0.8 lab signatures differ.

## One consolidated acceptance run, with minimal interaction
1. Open reader with its original bundled synthetic EPUB. Verify title, line wrap, scroll/pagination,
   3 system safe areas (status/camera cutout, nav/gesture, landscape), accessibility font scales,
   light/paper/night appearance, native selection/copy, tap target sizes, no unexpected loading
   overlays or external browser. Footnote displays author text; follow existing note only on tap.
2. Read an exact user-selected permitted local EPUB; verify import and library independence.
   Book can remain entirely offline. No broad file permission. Preserve exact bookmarks. If the
   user chooses a book from Downloads, access only that chosen file.
3. Offline audio: listen briefly; confirm sound matches source; page highlight follows audible
   segment, never moves before audio; pause/seek/previous; switch text↔read+listen↔listen only
   without resuming unintended audio. Briefly lock screen (user decides) and confirm MediaSession
   controls, audio focus and no disconnect. Avoid placing calls/interrupting emergency services.
   Check cold start and after app re-open; verify no lost cursor. Record approximate audible delays.
4. Prior-context return: use a known anchor within a paragraph; invoke Before this page and check
   every quoted word is earlier. Deliberately select repeated/cross-paragraph text to verify
   conservative unavailable state. Exact user marks only; verify remember, reopen, and opt-in related
   marks across a test book. No background inference.
5. If the owner opts in to local model diagnostics disclosure, check Gemini Nano availability. Record
   device OS and AICore model/feature, do not bypass regional restrictions, quota or locked-bootloader
   checks. If model is missing, show Download and the user chooses whether to incur storage/data.
   After ready, run two original synthetic excerpts (English and Spanish) and measure cold/warm
   wall-clock latency; exact quotation + useful cautious explanation, no tool calls or future plot.
   Local inference must work without reliable internet, but changing connection briefly requires
   separate user approval. Never disable communications in a way that blocks essential service.
6. Only if user separately approves connected AI: official browser login for ChatGPT plan, consent
   and verified app-specific usage/credit limits before a single synthetic source request. The
   user handles official sign-in or strong auth if needed; no password/token extraction. Confirm
   note appears in reader, model label correct, no background request and no raw token in logs.
   If plan unavailable or denied, stop on-device only; no purchase, API billing fallback or account
   switching. Sign-out/revoke test only if user authorizes.
7. Record exact lab versions and observations; failure isn't evidence of pass. No actual production
   readiness claim until physical reading/listening and the optional lanes' relevant checks pass.
   If a device environment is unavailable, stop that check and continue independent development.

For local Nano quality evaluation use ten synthetic cases in nano-lab/pilot-eval.json, at most two
initial requests unless user asks for more testing; quota/battery limits and safety protections
are never bypassed. Mark output rejection as safe failure, not success; exact evidence doesn't prove
the interpretation is accurate. Compare against simple offline exact excerpts first.

## Version 0.10 additions
Verify the 0.10 reader certificate matches the 0.8/0.9 reader and optional matched AI
Link. In the synthetic edition, check paper/night dialog readability, exact two-source
comparison, optional one-question reflection, silent cancel, and reaction field privacy.
Enable played memory only by explicit choice. Interrupt an utterance, complete another,
then compare receipts and rewind. The interrupted utterance and future receipts must not
appear in earlier remembered context; disabling or clearing must invalidate queued data.
Request a neutral launcher entrance only if desired; inspect the actual launcher entry
for absence of book/position information and tap to verify resume without autoplay.
During a pending AI request, navigate away within the same edition or change mode; no
outdated response should appear. Record real model latency only if local inference is ready.

## Persistent release identity and progress acceptance
The temporary 0.10 beta is already available. Do not uninstall it or import a
large permanent library there; its ephemeral lab key was not recoverable after
a cloud reset. A separate package pair, built unsigned using the stable Gradle
lane, is reserved for a durable owner-controlled key. Never install the stable
candidate with a transient debug cert. Verify matching signature and actual
package names on any later signed pair. The stable bridge must not authorize a
lab app even if the signatures match. No account login is part of the offline
reader acceptance test.

Once the stable pair has been signed and its installation authorized, use a
synthetic EPUB to test export to a user-selected local file. Verify the destination
bytes, then import into the exact edition and preview the additional bookmark
count, keeping the current cursor by default. Test cancel, different edition,
corrupt file, duplicate/unchanged bookmark, explicit exported cursor, and reopen
to prove durable position. No removal of local bookmarks, no automatic audio,
no account data. Test intentionally failed provider write and confirm the
original library remains usable. Finally test a signed in-place update with the
same durable certificate and a higher versionCode; verify existing bookmarks
and position after update. This is required before claiming permanent readiness.

## Offline resource-policy preflight
The 0.12 stable preflight strengthens passive-reference admission and revalidates
old editions on policy changes; stable unsigned release supersedes 0.11 for signing.
Use the 0.10 beta only with the synthetic bundled title or a reputable EPUB. The
beta's earlier gate did not independently detect all hidden passive references;
the reader still lacks network permission, and no exploit or data access was shown.
When a signed candidate can be tested, verify that imports with harmless synthetic
nonlocal references fail before opening, the original files remain unchanged,
and known ordinary EPUBs still open. Verify actual WebView isolation of content/file
URLs and app assets using isolated, synthetic targets, not user files and not a
real external server or personal data. Verify that source hyperlinks remain inert
and navigation/highlights continue to work. Actual installation and this test both
require prior owner authorization.
