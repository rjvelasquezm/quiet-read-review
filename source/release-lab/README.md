# Stable Quiet Read release identity and safe beta migration

The 0.10 delivered APK uses a temporary debug signing identity. Its SHA-256 certificate
is 3744e60eaea9377f01cf4784382129a74abde3e60d18120b671f1552fb6c2d59.
The subsequent cloud workspace reset removed the original build directory; no recoverable
copy of this key has been found. The original APK remains downloadable and verifiable.
It is suitable for synthetic / disposable reading tests, not for a permanent personal
library whose progress must survive upgrades. Do not uninstall or clear an existing lab.

## Owner-controlled signing (not performed)
- Keep a long-lived app-signing private key solely on the owner's durable, authorized mini PC.
  Generate there only with consent and use a private directory with restrictive permissions.
  Use a strong passphrase supplied through the terminal or secure local keyring. Do not pass
  the passphrase on a command line, in logs, chat or a repository. Make an owner-controlled
  encrypted offline backup and keep only the public certificate fingerprint in source/docs.
- Build and align unsigned APKs from pinned source/dependencies in the disposable cloud
  workspace. Send only the unsigned artifact and its hash to the signing computer; verify
  package, version, hash and alignment before signing. Sign both reader and optional AI
  companion with the same durable key where signature-protected IPC is used.
- Publish only after signature, package and version are verified. Keep the unsigned
  artifact plus source in Library, not the private signing key or passphrase.
- The next long-lived app can use a package separate from the temporary lab so a beta
  remains installed; its corresponding bridge package, AIDL namespace/signature permission,
  package visibility, content references, and manifest must be reviewed together.
- The reader must support an explicit progress export/import before a production rollout.
  Existing 0.10 does not have the export UI. If a user imported real EPUBs in 0.10, preserve
  the lab and the original book files. Do not promise migration of 0.10 bookmarks without
  an actual authorized extraction mechanism. An APK cannot be updated with a different
  signing key; keeping an APK isn't equivalent to retaining its signing private key.

## Portable progress transfer prototype
A new host-only core (PortableProgress.java, progress-lab/PortableProgressChecks.java)
exports one exact edition's current cursor and bookmark metadata to a bounded, checksummed
binary file. An input is untrusted and requires the actual same EPUB hash. It cannot overwrite
a mismatched existing bookmark; a conflicting ID stops the merge. Default keep local
cursor, explicit choice to restore exported cursor. All incoming locators require actual
edition validation before any app journal change. State is silent, no autoplay or AI call.
No EPUB bytes, remembered receipts, reading history, account credentials, preferences or
narration settings are included. Locator metadata and bookmark labels can include short
private quotations; UI should disclose before writing to the user's chosen storage.
The format is not encrypted and checksum is not an authenticity guarantee.

Before integrating: use Android CreateDocument / OpenDocument, only selected file, no broad
storage access. The final commit must occur on the existing single-writer journal after
re-checking exact edition and same unchanged local state; don't update visible state until
durable save succeeds. Show added/identical bookmark counts and cursor choice. Stop on
damaged/recovery journal, stale preview, invalid locator, oversized file or conflict. Keep
read-only import preview distinct from write. Never change audio/AI account state. For later
versions also consider a separate opt-in transferable explicit mark ledger, not automatically
played receipts or hidden user data. Actual Android import/export, upgrade, signed release
and physical acceptance remain untested. 24 JVM host assertions pass.

## Implemented preflight lane
The normal Gradle build remains the disposable lab. The explicit
`-PquietStable=true` setting switches application IDs to `com.quietpixel.reader`
and `com.quietpixel.reader.ai`; the bridge's signature permission becomes
`com.quietpixel.reader.ai.BIND_PRIVATE`. Each side derives its allowlisted peer
from its build configuration while the Java/AIDL namespace remains unchanged.
Stable debug variants are disabled so the production application IDs cannot be
accidentally emitted with the ephemeral Gradle debug signer. Release variants are
unsigned before owner-controlled signing. Same-signer identity is not sufficient:
the bridge independently requires the correct reader package and rejects the
other lane. The temporary lab app can stay installed.

Build unsigned candidates on the cloud after dependencies are restored:
`gradle -PquietStable=true :app:assembleRelease :planbridge:assembleRelease`.
Use `verify-unsigned-pair.py BUILD_TOOLS READER_APK BRIDGE_APK` to check both
manifests and hashes before sending the unsigned artifacts to the signing machine.
Then use `sign-verified-apk.sh BUILD_TOOLS INPUT EXPECTED_SHA256 PACKAGE
VERSION_CODE KEYSTORE ALIAS CERT_SHA256 OUTPUT` independently on both, with the
same durable owner certificate. It validates input hash, actual package/version,
refuses signed input and public key-file permissions, aligns, prompts normally,
verifies exact cert and never overwrites a file. No secret arguments. A local
synthetic test using a disposable certificate passed the positive signing path and
seven denial/mismatch cases; no test private key or APK retained. This is not
evidence of an existing user signing identity.

The 0.11 candidate integrates explicit Android document-provider export and restore:
the former reads back the chosen destination before calling it verified; the
latter validates same EPUB edition, local reading order and exact quoted highlights,
shows added/already-present marks and cursor choice, and commits on the same
serialized journal writer only if the preview still matches the existing state.
No write on preview/cancel. Local bookmarks cannot disappear or be replaced by the
import. The book and account contents remain private. Real SAF provider behaviour,
external storage interruption, app update, physical navigation/reading/voice and
optional model access still require controlled handset acceptance.
If there is no saved cursor yet, the import presents only the explicit restore
exported position choice rather than promising to keep a nonexistent place.

## Developer verification preflight (December 2026)
Before the first durable installation, check eligibility of both
com.quietpixel.reader and com.quietpixel.reader.ai in the official Android
Developer Console or ID Status API when authorized. Package registration and
the public signing certificate are separate from APK signing. Google offers a
personal limited-distribution route for up to 20 devices; account setup, 2-step
verification, device sharing and registration require the owner's authorization.
One verified signing key may simplify registering the second package under
the same developer account. Regional enforcement from September 2026 and a
phased global rollout in 2027+ do not establish a universal January 1 cutoff.
No developer account or registration was created. Do not interrupt temporary
beta testing or bypass any device verification requirements.
Sources:
https://developer.android.com/developer-verification/guides
https://developer.android.com/developer-verification/guides/limited-distribution
https://developer.android.com/developer-verification/guides/developer-console-api

0.12 preflight supersedes the prior unsigned 0.11 reader artifact after tightening
the passive-resource admission gate. The stable application IDs and companion
version remain unchanged. See PASSIVE-RESOURCES-DESIGN.md. Do not sign stale
unsigned artifacts; verify current source/build hash and package version before
owner-controlled signing.
