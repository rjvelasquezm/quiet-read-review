#!/usr/bin/env python3
"""Synthetic source, pinned bundled voice, host-only RTF and estimated gaps.
Does not claim Android realtime or physical playback. No recording persisted."""
import pathlib, subprocess, tempfile, base64, time
import numpy as np
import sherpa_onnx as s
root=pathlib.Path(__file__).resolve().parent
src=root/"readium-probe/app/src/main/java/com/quietpixel/readiumlab"
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
jdk=root/"toolchain/jdk/bin"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
text="The traveler arrived at dawn. She opened the letter. The last line changed everything. The story continued through a long sentence with a number of separate observations, each adding a detail that changed what we thought we knew, until the final explanation brought the entire passage together."
with tempfile.TemporaryDirectory() as classes:
    subprocess.run([str(jdk/"javac"),"--release","17","-d",classes,str(src/"SpeechSegments.java"),str(src/"PcmAudio.java"),str(root/"host-probes/SpeechPipelineProbe.java")],check=True)
    java=[str(jdk/"java"),"-cp",classes,"com.quietpixel.readiumlab.SpeechPipelineProbe"]
    result=subprocess.check_output(java+["narration","en"],input=text.encode())
    segments=[base64.b64decode(line.split("\t")[2]).decode() for line in result.decode().splitlines()]
    assert "".join(segments).replace(" ","")==text.replace(" ","")
    start=time.monotonic()
    tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
    print(f"Host model initialization: {time.monotonic()-start:.3f}s",flush=True)
    times=[]
    for i,phrase in enumerate(segments):
        cfg=s.GenerationConfig();cfg.sid=0;cfg.speed=1;cfg.num_steps=8;cfg.extra={"lang":"en"}
        start=time.monotonic()
        audio=tts.generate(phrase,cfg,lambda _,__:1)
        duration=len(audio.samples)/audio.sample_rate
        elapsed=time.monotonic()-start
        pcm=np.asarray(audio.samples,dtype="<f4")
        frames,peak=map(int,subprocess.check_output(java+["pcm",str(audio.sample_rate)],input=pcm.tobytes()).decode().split())
        assert frames==len(audio.samples) and peak>0 and audio.sample_rate==44100
        times.append((elapsed,duration))
        print(f"Phrase {i+1}: {len(phrase)} chars, audio {duration:.3f}s, synth {elapsed:.3f}s, RTF={elapsed/duration:.3f}",flush=True)
    old=sum(t[0] for t in times[1:])
    overlap=sum(max(0,b[0]-a[1]) for a,b in zip(times,times[1:]))
    def buffered_gap(depth):
        synth_ends=[]; play_starts=[]; play_ends=[]
        for i,(synth,duration) in enumerate(times):
            # A serial worker can prepare no more than depth future clips;
            # the current clip begins before requesting its initial successor.
            synth_begin=max(synth_ends[-1] if i else 0,play_starts[i-depth] if i>=depth else 0)
            synth_ends.append(synth_begin+synth)
            play_starts.append(max(synth_ends[-1],play_ends[-1] if i else 0))
            play_ends.append(play_starts[-1]+duration)
        return sum(play_starts[i]-play_ends[i-1] for i in range(1,len(times)))
    print(f"Model-only estimated in-passage boundary gaps: serial {old:.3f}s, one lookahead {overlap:.3f}s, two lookahead {buffered_gap(2):.3f}s. Not measured on Android.",flush=True)
