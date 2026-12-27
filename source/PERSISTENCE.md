# Quiet Read — position continuity checkpoint

This checkpoint extends the previously compiled **isolated** Readium fixture lab. It does not modify or replace the installed reader.

The Java reference reducer now has a local, two-slot, versioned position journal. It saves the exact publication revision, spine resource, source sentence identity and offset, the last mode, and all explicitly created bookmarks. Playback always restores paused. Checksums distinguish malformed/partial writes from valid snapshots. Saves use file synchronization and atomic replacement; recovery exposes a previous valid snapshot and retains damaged bytes on explicit confirmation, rather than silently starting over. An incompatible edition is not silently mapped.

Host test commands (JDK 21):
```
cd continuity-core
mkdir -p classes
java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -d classes Continuity.java ContinuityTest.java PositionJournal.java PositionJournalTest.java
java -cp classes ContinuityTest
java -cp classes PositionJournalTest
```

19 continuity and 23 persistence assertions passed, including repeated sentences, different chapter, Unicode bookmarks, interrupted temp write, damaged latest slot, explicit recovery, and both damaged slots. This is host filesystem verification only: Android I/O, renderer/MediaSession wiring, fsync semantics across actual power loss, performance and physical device testing remain required. The journal assumes one serialized writer per publication. It deliberately refuses unsupported atomic replacement rather than risking an incomplete snapshot. Current version contains no new Android build.

User's voice listening feedback: Supertonic 3 English and Spanish sounded good; KittenTTS English did not. Supertonic 3 is the offline neural front-runner, subject to real handset battery/latency and alignment tests.
