#!/usr/bin/env python3
"""Optional host-only native voice preset matrix. Not an Android AudioTrack test.
Run with the exact official sherpa-onnx 2.0.4 and sherpa-onnx-core 2.0.4
wheels installed in a separate Python path. Uses the existing restored APK assets.
No private text, network call, playback device or generated speech is retained.
"""
from pathlib import Path
import time
import hashlib
import importlib.metadata
import numpy as np
import sherpa_onnx as s

root=Path(__file__).resolve().parent
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
assert importlib.metadata.version("sherpa-onnx")=="2.0.4"
assert importlib.metadata.version("sherpa-onnx-core")=="2.0.4"
for f in files:
    p=model/f
    print("SHA256",hashlib.sha256(p.read_bytes()).hexdigest(),f,flush=True)
t0=time.monotonic()
tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(
    supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),
    num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
print("Engine",tts.num_speakers,"voices",tts.sample_rate,"Hz","init",round(time.monotonic()-t0,3),"s",flush=True)
assert tts.num_speakers==10
assert 8000<=tts.sample_rate<=48000
texts={"en":"The page is quiet, but the idea is alive.",
       "es":"La página está en silencio, pero la idea sigue viva."}
def generate(lang,sid,speed):
    cfg=s.GenerationConfig()
    cfg.sid=sid;cfg.speed=speed;cfg.num_steps=8;cfg.extra={"lang":lang}
    event_counts=[]
    t=time.monotonic()
    a=tts.generate(texts[lang],cfg,lambda x,progress:(event_counts.append((len(x),float(progress))) or 1))
    elapsed=time.monotonic()-t
    sig=np.asarray(a.samples,dtype=np.float64)
    assert a.sample_rate==tts.sample_rate
    assert 0<sig.size<=a.sample_rate*60 and np.isfinite(sig).all()
    rms=float(np.sqrt(np.mean(sig**2)));peak=float(np.max(np.abs(sig)))
    assert rms>1e-4 and peak>1e-3,(lang,sid,speed,rms,peak)
    duration=sig.size/a.sample_rate
    assert event_counts and sum(n for n,_ in event_counts)>0
    print(f"{lang} voice={sid+1} rate={speed:g} samples={sig.size} duration={duration:.3f}s time={elapsed:.3f}s RTF={elapsed/duration:.3f} RMS={rms:.5f} peak={peak:.5f} callbacks={len(event_counts)}",flush=True)
    return duration

for lang in texts:
    for sid in range(10):
        generate(lang,sid,1.0)
    slow=generate(lang,0,.7)
    fast=generate(lang,0,1.6)
    assert slow>fast,(lang,slow,fast)
print("PASS: 20 language/preset combinations + 4 speed endpoints; non-silent finite audio and callbacks, no Android audio output claimed.",flush=True)
