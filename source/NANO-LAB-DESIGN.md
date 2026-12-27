# Quiet Read 0.8: first on-device AI lane
Verified official Google docs December 27 UTC: ML Kit Prompt GA version 1.0.0 (December 14 docs).
Google explicitly lists Pixel 11 and Pixel 10 families under Gemini Nano 4; actual availability and
model version depend on RAM, Android, bootloader state, AICore configuration and download.
https://developers.google.com/ml-kit/genai
https://developers.google.com/ml-kit/genai/prompt/android/get-started
https://developers.google.com/android/reference/kotlin/com/google/mlkit/genai/prompt/GenerativeModel
https://developers.google.com/android/reference/kotlin/com/google/mlkit/genai/prompt/GenerateContentRequest.Builder
https://developer.android.com/ai/gemini-nano
The official Google Maven genai-prompt:1.0.0 AAR downloaded and inspected: SHA256
d48e3a737e8dfaa67618969be2d57a789752747e7c658b0abd395f6e461e3332.
Its own manifest declares the AICore bind permission and package query; it does not declare INTERNET.
The POM includes data transport dependencies; review final merged reader permissions and components.
The reader must retain explicit removal of INTERNET and ACCESS_NETWORK_STATE. No cloud provider
subscription is involved for the local lane. Android system model download may require connectivity;
AICore handles local inference (no request server billing), not the Gemini consumer subscription.
 
Implementation: user opens Offline AI under the reader menu, model status and capability checked first.
Available + SYSTEM_PROMPT enables short local explanations in text selection and optionally the exact
previous-return-point dialog. Downloadable shows a separate opt-in model asset download, with progress;
downloading/unavailable explains status without sending text or changing reading. No auto model setup,
no warmup, no background inference, no cloud fallback. If the user chooses the local mode, only selected
exact resolved source <=2500 chars is used, one request, actual token count vs current device limit with
160 output + 32 reserve, no tool schema/cache/session ID, thinking off. Foreground and book-ticket checks
gate work and result. Cancel or leaving app stops waiting. Output requires a natural stop, one candidate,
no tool calls, exactly two bounded lines with exact in-source quote + interpretation. Quote proof
does NOT establish truth of the explanatory note. Generated output plain text with explicit AI label.
No note/history persisted. Local model failure does not affect basic reading, exact context or audio;
no automatic retries when busy/quota-limited. The separate ChatGPT plan option remains visibly distinct,
requires installed same-signed AI Link, prior consent and each selected exact source preview.
 
Host fixture tests use only synthetic text (24 checks for exact quote, format, truncation, tools,
limits, Spanish, links, controls, token arithmetic). Official SDK artifact API inspected via javap.
No actual Gemini Nano inference, availability, GPU/NPU speed, language quality, model download, token
limit on the owner's device, or physical text selection has been tested. Do not claim those.

Privacy correction from official Google ML Kit terms and data disclosure:
https://developers.google.com/ml-kit/terms
https://developers.google.com/ml-kit/android-data-disclosure
https://developers.google.com/ml-kit/genai-terms
Google states input/output stays on device, but ML Kit may send metrics (including identifiers, app/device,
input/output size, latency, events/errors) and contact the server for model updates. Thus do not promise
zero metadata transmission by the Android system. Reader itself has no INTERNET. Before any SDK init
or feature status query, explicit local-AI enable disclosure; link to Google disclosure available on tap.
Disable stops further reader calls and clears consent, but does not uninstall Android model assets.
Official MlKit.initialize API allows removing MlKitInitProvider and manual initialization:
https://developers.google.com/android/reference/com/google/mlkit/common/MlKit
Implemented one process-wide lazy initialization after opt-in only; no SDK auto-init provider in manifest.
No changes to Google SDK internals or safety features. No geographical or quota bypass. User's personal
lab is adult-directed; actual model availability is tested only on authorized supported device.
