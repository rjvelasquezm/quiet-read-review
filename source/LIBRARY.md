# Quiet Read Library Lab 0.5 (compiled isolated Android candidate)
Actual Android build, not installed or run on a phone. Previous 0.2.0 user app is untouched.
No production signing, migration or claim of physical acceptance.

## Reader library, privacy and integrity
- Native Android OpenMultipleDocuments, accepts individually selected local files from Downloads
  or another document provider; max 20 at once, no broad filesystem permission, no URI grant saved.
  Selection imports an unchanged private copy; never deletes or changes source. Library title and
  menu open a finite shelf; choose a book explicitly, opening never starts narration automatically.
- EpubArchive.java stages bounded ZIP bytes, SHA256 immutable edition identity, validates EPUB
  mimetype/container/OPF/spine, duplicate/unsafe paths, ZIP entry count, declared and actual
  expanded sizes, CRC/ratio, constrained XML and conservative active markup checks. It rejects
  protected books and unrecognized content encryption, no password guessing or decryption.
  Legitimate EPUBs with standard IDPF font embedding obfuscation only are admitted if all
  references are actual manifest-declared font resources with exact algorithm URI; stored bytes
  unchanged. Readium's own standard EpubParser uses EpubDeobfuscator for normal font rendering,
  no license bypass or extraction of embedded fonts. No other obfuscation/encryption.
  W3C: https://www.w3.org/TR/epub-33/ . EPUB limits: 128 MiB input, 768 MiB expanded, 128 MiB entry,
  8 MiB XHTML/SVG markup, 2 MiB metadata, max 10,000 ZIP entries. Scripts, active elements,
  event handlers, declared remote resources rejected; this is conservative admission, not a
  proof of WebView sandbox security. Future compatibility broaden by test, never bypass DRM.
- Actual Readium PublicationOpener called on staged local file, restricted/protected publications
  and missing spine fail before commit. Stage closes on failure. Complete edition directory is
  committed by same-filesystem atomic rename after validation; dedup by content SHA, even if
  file title or filename differs. Same title with different source bytes is separate edition.
  Damaged existing record refuses overwrite. Committed editions scanned on library reopen,
  including after Activity cancellation immediately after successful commit.
- Process-wide FixtureStore holds records per immutable edition ID; each book has independent
  checksum/two-slot PositionJournal, independent bookmarks, and actual full Readium locator JSON.
  Audio service captures book ID explicitly; EditionRoute tokens invalidate old generation
  before closing old audio. Late callbacks never get routed to the selected book by implication.
  Activity book switch stops old audio, preserves old legitimate anchor, cancels stale view tasks,
  opens independent publication handle, restores selected edition's record; default reopen silent.
- The prior integrated offline narrator, background service, quiet design/appearance remain.
  User book data never sent to cloud or paid API. App contains only original synthetic fixture,
  six OFL fonts+licenses, pinned local voice model. No Internet, storage or network-state permissions.

## Tests (host, NOT Android runtime)
Actual host test suites: 19 continuity, 23 persistence, 74 segmentation, 14 focus, 24 style/contrast,
70 import admission, 10 edition route, 8 multi-edition journal = 242 assertions. Original fixture
and two independently downloaded EPUBs accepted by actual Java admission-and-storage path,
byte-identical; hostile malformed/traversal/DTD/script/encryption/zip-ratio cases rejected, no
partial visible book. The Kotlin Android Readium/SAF adapter compiles; parser and device runtime
still need direct test. Official EPUBs are NOT bundled or redistributed:
- Edwin Lefèvre, *Reminiscences of a Stock Operator* (1923, U.S. public domain), official Project Gutenberg
  page https://www.gutenberg.org/ebooks/60979 ; actual EPUB3
  https://www.gutenberg.org/ebooks/60979.epub3.images
  SHA256 9ac54344941f287af4dcbe2c6eb5e3610a4c34239bff2dedb2fc025314506f3b.
- Teresa de la Parra, *Ifigenia* (original 1924, Banesco freely offered modern edition contains
  additional editorial material; use publisher's own link).
  https://www.banesco.com/biblioteca-digital/coleccion-clasicos-venezolanos-narrativa-ifigenia/
  official EPUB https://banescoprod-2026.s3.amazonaws.com/wp-content/uploads/2025/07/ifigenia.epub
  SHA256 4941a76970c09f0e357167547038f73d8e1dc988168922e14a03655dae062a3c.
  This is the real-world test that exposed normal IDPF font-only obfuscation; added narrow
  recognition, never extracts or rewrites those fonts or text.

## Remaining acceptance
Actual Pixel separate app pilot required: import 2–3 locally available copies via system picker,
open airplane-mode after original source becomes inaccessible, navigate/read/listen bilingual,
check source charts/math/emphasis/footnote return, close/restore and same-edition bookmarks.
Swap while audio is playing and verify old stream actually stops before new begins, fast switches
and process recreation, no stale callbacks or lost locators. Lock screen 30-minute, focus/call/noisy
interrupts, Bluetooth and battery; UI safe insets and accessibility settings. Preserve old app,
book files and existing production data; no uninstall or automated device changes.
No protected Kindle/Audible import, no PDF/TXT in new engine yet (earlier app can import TXT).
Next: real import/platform acceptance and contextual low-noise source notes; avoid overstating
the APK until it actually runs. User's original library access/migration and model license remain.
