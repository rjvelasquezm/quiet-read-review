# Quiet Read background playback fixture 0.3
Compiled isolated lab, original fixture only; NOT installed or run on Android. It is not production.

## Actual code
- `NarrationService` is a non-exported Media3 MediaSessionService, foreground media playback type;
  manifest only ordinary foreground service, foreground media playback, wake lock and signature
  dynamic receiver permissions, no Internet or network-state permission.
- The activity binds/unbinds, never pauses when its screen stops. The service opens its independent
  Readium publication and owns one TtsNavigator, MediaSession and actual auditory state.
  A user press starts the service and promotes it before asynchronous opening/synthesis.
  Mode switch between immersive/listen changes only the visual representation. Explicit read/
  stop returns last seen audible locator and stops the engine. No automatic playback after
  process death; START_NOT_STICKY, stale media controls fail closed, task removal stops.
- System controls are provided by Media3 session; session accessible only to app/trusted
  controllers, Android platform actual lock-screen/headset behavior must be verified.
- The process-wide FixtureStore is the only journal writer; Activity and service share full
  edition-bound locators and immutable bookmarks. Current audible locator saved only when
  Readium gets our engine's actual nonzero playback-head range. Manual reading persisting
  only after deliberate touch. A recovered or failed journal remains write-protected.
- Focus: Readium 3.4.0's TtsSessionAdapter ignores return of updateAudioFocus and treats
  WAIT_FOR_CALLBACK as continuing. Its setter ignores handleAudioFocus and only changes
  internal focus manager, while getter remains media/speech. Media3 1.11.0 maps
  USAGE_VOICE_COMMUNICATION_SIGNALLING to AUDIOFOCUS_NONE. We use that exact pinned behavior
  to disable the adapter's internal manager; our service requests actual media/speech focus
  exactly once via platform AudioManager, honoring focus losses/duck requests with pause
  and no automatic resumption. Readium still handles noisy routes. AudioTrack uses actual
  media/speech attributes, system-only capture policy. The engine refuses to output if lease
  is not granted and rechecks at playback observation. The workaround must be checked if
  dependencies are upgraded; don't ship based on compilation alone.
- Focus lease host tests: 14 assertions including stale grant/loss, unsolicited grants,
  no autoplay and cancellation. Bounded 15-minute non-refcounted wake lock while preparing/
  playing only (renewed every 10 minutes); 120s no audible range watchdog stops stalled
  narration and releases focus/lock. No background screen-on requirement, no permission
  prompts or battery-optimization exemptions.
- Host coverage total 130 checks: prior 19 continuity, 23 journal, 74 segmentation +14 focus.
  No platform tests passed yet.

Sources:
https://developer.android.com/media/media3/session/background-playback
https://developer.android.com/media/optimize/audio-focus
https://raw.githubusercontent.com/readium/kotlin-toolkit/3.4.0/readium/navigators/media/tts/src/main/java/org/readium/navigator/media/tts/session/TtsSessionAdapter.kt
https://raw.githubusercontent.com/androidx/media/1.11.0/libraries/common/src/main/java/androidx/media3/common/audio/AudioFocusManager.java

## Required physical acceptance, not yet performed
1. In airplane mode: open original fixture, verify visually actual audio, English/Spanish and
   sentence highlights; no internet permission or system TTS; switch immersive/audio while sound
   continues. 30-minute screen-off on Pixel, including minimal clear lock-screen control.
2. Lock screen and Bluetooth/headset play/pause, unplug, incoming call & other focus request,
   temporary/permanent loss/duck; confirm zero continued speech, no auto-resume. Check low
   battery/thermal, screen-off CPU and wake-lock release, first sound latency, sustained speed,
   underruns, process termination; enforce no spontaneous restarting.
3. Explicit read mode, bookmark jump and return, manual detached follow, rotation, background/
   foreground, saved position and bookmarks intact. No queued locators treated as audible.
4. Pause/seek mid-sentence currently replays an utterance, no fake word timestamps. Physical
   tests must detect stale callback/fast switch; exact intra-phrase resume not implemented.
5. Actual EPUB import, migration/rollback from original user reader, typography and attention
   experience, model license clearance, production signing all outstanding.
