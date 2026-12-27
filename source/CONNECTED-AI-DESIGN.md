# Quiet Read: use existing subscriptions, keep the book as the UI (Dec 26)
the owner's design requirements: low-friction spoiler-locked re-entry, one-tap text↔audio,
one finite feed-intercept portal, local inline explanations, optional chapter-end sparring,
local cross-book links to exact prior passages, no streaks/badges/feed/mandatory chatbot.

## Direct ChatGPT connection — first choice
Official Sign in with ChatGPT (preview) supports eligible Plus/Pro personal/open-source local
projects with their existing plan; ordinary API billing is separate. Read:
https://developers.openai.com/siwc/token-sharing-open-source
https://developers.openai.com/siwc/token-sharing-open-source/sign-in
https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference
https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions
https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations
https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt
This is a supported direct Responses API mechanism, not scraping ChatGPT or reusing Codex
tokens. The OSS/local public client registration uses dynamic_agent_client, actual app name
Quiet Read and stable opaque UUID/key-derived host id, loopback 127.0.0.1 auth callback with
system browser, fresh state/nonce/PKCE-S256. Retain issued client ID and validate OIDC JWT
signature via official discovery/JWKS, issuer/audience/nonce/expiry and subject/registration;
verify granted resource.invoke and chatgpt.tokens.use.direct before API access. Use Android
Keystore AES-GCM encrypted local credentials, no secrets in URLs/logs except documented
ID token hint to auth endpoint, no browser storage. Refresh rotates atomically/serialized,
sign out revoke and delete, no token sharing with book renderer. Device flow feasibility
must be proven; commercial mobile docs use App Links and existing client registration,
OSS local flow is documented loopback. No dedicated native mobile SDK, use compliant OIDC.
One optional, clearly labeled Connected flavor of same reader; core works offline. Separate
offline flavor retains zero network permission. Connected user signs in once in system
browser, replies appear in the reader. No credentials, OAuth consent, API calls or charges
without user's authorization. No need to access user ChatGPT memory/conversations.
Catalog GET https://api.openai.com/v1/models with own authorized token, filter list visibility,
show authorized model slug/name. POST public /v1/responses with own token, store=false,
stream=true, array input, instructions/developer role, no tools by default. Current preview
omits max_output_tokens, previous_response_id, temperature, and other listed fields.
Short explicitly bounded prompt, cap client response stream and deadline, accept only
response.completed; never treat interrupted/limit/error as successful. No fallback to billable
API, no purchased credits, user-visible quota/manage usage. Untrusted EPUB passages are data,
not instructions. Send only permitted bounded source excerpt after user opt-in or per-action
consent; no whole books or private notes automatically uploaded.
## Claude and Gemini
Anthropic official guidance says own subscription-signed unmodified Claude Code / claude -p
and Agent SDK currently count toward plan; product integration restrictions on Claude.ai login
and intermediation apply. Investigate personal local official binary runner; no collected tokens,
no third-party account proxy, no guarantee phone-native support.
https://support.claude.com/en/articles/15036540-use-the-claude-agent-sdk-with-your-claude-plan
https://code.claude.com/docs/en/legal-and-compliance
Google AI Pro individual account Antigravity CLI supports headless -p; official app sign-in,
SDK auth separate API key/ADC/local. No extra spending credits, avoid old Gemini CLI.
https://antigravity.google/docs/cli/headless/
https://antigravity.google/docs/install/
A private helper may return results inline without jumping to other app, but Android ABI,
local credential auth, IPC and actual quota need validation. Direct ChatGPT preferred.
Gemini Nano through ML Kit/AICore and LiteRT-LM local model pack are offline candidates,
test availability/latency on Pixel and no background download or cloud fallback.
https://developer.android.com/ai/gemini-nano
https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md
Keep reader/TTS independent of model loading, prefer fast optional local recaps and cloud only
on explicit choice. No assumption consumer subscriptions include normal API keys.
## Source-bound cognition
Canonical edition ID + ordered spine/paragraph/UTF16 offset, with proof (audio completed,
user mark, previously displayed). Default re-entry excerpt only prior source ranges <= cursor;
never give future chapters even after user jumps; no treating viewport as proof of comprehension.
Generated recap can still hallucinate from pretraining: first ship exact quotes with checked
source spans; generated note clearly distinct, verify citations, bounded material, no claim
absolute spoiler guarantee. A forward prompt should ask a genuine question based on already
encountered text, not pull from tomorrow's page; forward preview opt-in nonfiction only.
One user-requested resume tile, no unsolicited algorithmic notifications or endless feed.
Optional in-place footnotes/marginalia and user-initiated chapter sparring; no compulsory quizzes.
Cross-book explicit local retrieval exact cited previously marked/read sources; no invented
contradictions, no leakage of unencountered text from other chapters/editions.
cognition-lab/SpoilerEnvelope.java is tested host reference only, deliberately not yet wired;
need actual source resolver and capture, do not claim gate active in 0.5.
