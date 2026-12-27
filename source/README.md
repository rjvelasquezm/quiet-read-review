Quiet Read audio continuity reference, Dec 26 2026.
This is NOT an installable reader or production build.

19 host assertions pass with ECJ 3.40, Java 17 target and Java 21 runtime:
  java -jar /path/to/ecj.jar -17 -proc:none Continuity.java ContinuityTest.java
  java ContinuityTest

The reducer models a single semantic cursor, independent explicit bookmarks,
mode transitions, actual-playback-only updates, visual scroll detach, rejoin,
seek, voice change, callback generation + sequence ordering, failure and
restart. It uses fixture anchors, not actual Readium locators or actual audio.
Actual player, position serialization, service and Android layout not demonstrated.

readium-probe is a separate scratch Android app with only an original
bundled test book, Readium 3.4.0 and no INTERNET permission declared.
Build using Android SDK 37.0, build tools 37.0.0, JDK 21, Gradle 9.7.0.
Supply local.properties for your SDK directory and normal network proxy if needed.
Do not use this as an update to com.quietpixel.read, and do not install on a
user device without separate acceptance. No user books, data or signing keys.

Follow-up: this version has a successfully compiled debug fixture APK, separate
package com.quietpixel.readiumlab. It renders only the bundled original EPUB
when executed; actual rendering is not yet observed or claimed. Verified v2
signature and final requested permissions: WAKE_LOCK and package's own
signature-level dynamic receiver permission; no INTERNET or ACCESS_NETWORK_STATE.
Use the official pinned Kotlin Gradle plugin 2.4.20, AGP 9.3.1, Gradle 9.7,
JDK21, Android SDK Platform 37.0, Build Tools 37.0.0. Preserve existing Quiet Read.
The source and debug APK are for testing, not user production release.

### Latest preflight
Version 0.12 retains explicit portable cursor/bookmarks export and restore and an unsigned,
side-by-side stable package lane. The 0.10 APK is the temporary device beta, not a permanent
release. The durable signing/backup design and test status are in release-lab/README.md
and PHYSICAL-PILOT.md. No private signing material, imported EPUB files, model weights,
accounts, compiled outputs or caches belong in the source archive.
0.12 also strengthens the passive resource admission gate, retains local style and
revalidates older cached admissions without replacing book files. See
PASSIVE-RESOURCES-DESIGN.md and PASSIVE-RESOURCES-VERIFICATION.txt.
