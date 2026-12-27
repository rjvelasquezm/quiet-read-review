# Quiet Read lab 0.6: an offline reader with optional network isolation
The reader remains the only reading UI. The 2.9 MB optional AI Link APK has no launcher Activity; it is a
same-signed, signature-permission Android service. The reader does NOT have INTERNET, external storage,
or cloud backup permission. Provider access/refresh/ID tokens never cross Binder. The service only accepts
calls from same-signed com.quietpixel.readiumlab (UID+package check), uses Android Keystore AES-GCM
and app-private no-backup AtomicFile, retains a protected registration for reauthorization, and calls
the documented public OpenAI endpoints only. Lab supports one active account; multi-registration,
secure release signing and physical Keystore tests remain.
 
Reader menu: optional reading AI settings, system-browser Continue with ChatGPT for initial consent,
usage controls link, user-selectable preferred model, sign-out; no mandatory login. Text-selection action
"Explain" captures only actual selected Readium locator text in the active immutable edition, bounded to
5,000 characters and rejects wrong/stale book callbacks. User sees exact submitted selection and explicitly
approves every request. Networking companion never sees book files or other passages, titles or notes.
Results appear in a small native dialog; no full-screen chat feed. Preferred model saved locally; a
five-minute in-memory catalog cache avoids repeated model discovery. Anonymous/ineligible connection fails
closed. Provider plan or configured credit usage is controlled in ChatGPT Settings; no separate API billing,
purchase, fallback, automated calls or inference retries. First real user sign-in and request require explicit
consent and review of usage/credit limits. Real Pixel behavior not yet demonstrated.
 
Readium author footnotes are native plain-text dialogs and retain a deliberate Go to note action; reader
never automatically opens an external URL from a book. Actual rendering and selection integration compiled,
not claimed tested on hardware. Note display is intentionally separate from the author, transient (no
persistent generated notes yet). Future work: exact prior source provenance/resume, optional offline
AI provider, stronger no-credit UX, interruption/lifecycle cancellation, multi-account handling, full 
native selection and footnote QA, physical TTS/session acceptance.
