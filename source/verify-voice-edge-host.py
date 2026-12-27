#!/usr/bin/env python3
"""Host-only original-text cases for the exact shipped neural voice assets.
No private content or generated audio saved, and no Android speaker claim.
Each case runs in a separate process (native failures cannot mask later cases).
"""
from pathlib import Path
import sys,subprocess,time,hashlib,importlib.metadata
import numpy as np
import sherpa_onnx as s
root=Path(__file__).resolve().parent
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
cases={
 "asterisks":("en","* * *"),
 "emdash":("en","—"),
 "scene":("en","• • •"),
 "asterism":("en","⁂"),
 "number":("en","724"),
 "currency":("en","−$100.50"),
 "math":("en","x² + y² = z²"),
 "unicode_spaces":("en","A\u00a0quiet\u202fpage\u2007can still be read."),
 "url":("en","https://example.org/article?chapter=12&section=3"),
 "english_abbreviations":("en","Dr. Smith asked whether the 3.5% increase mattered."),
 "spanish":("es","¿Cuánto costó? Un total de 12,50 euros; ¡qué curioso!"),
 "emoji":("en","☀"),
}
if len(sys.argv)==1:
 assert importlib.metadata.version("sherpa-onnx")==importlib.metadata.version("sherpa-onnx-core")=="2.0.4"
 for f in files:print("SHA256",hashlib.sha256((model/f).read_bytes()).hexdigest(),f,flush=True)
 errors=0
 for name in cases:
  try:
   run=subprocess.run([sys.executable,__file__,name],capture_output=True,text=True,timeout=35)
   print(run.stdout.strip(),flush=True)
   if run.returncode!=0:print("CASE FAILED",name,run.returncode,run.stderr[-400:],flush=True);errors+=1
  except subprocess.TimeoutExpired:print("CASE TIMEOUT",name,flush=True);errors+=1
 print("Cases",len(cases),"process/PCM failures",errors,flush=True)
 sys.exit(1 if errors else 0)
name=sys.argv[1];lang,phrase=cases[name]
tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
cfg=s.GenerationConfig();cfg.sid=0;cfg.speed=1;cfg.num_steps=8;cfg.extra={"lang":lang}
events=[];start=time.monotonic()
a=tts.generate(phrase,cfg,lambda x,p:(events.append((len(x),float(p))) or 1))
pcm=np.asarray(a.samples,dtype=np.float64)
assert tts.sample_rate==a.sample_rate==44100
finite=bool(np.isfinite(pcm).all())
peak=float(np.max(np.abs(pcm))) if pcm.size else 0
rms=float(np.sqrt(np.mean(pcm**2))) if pcm.size else 0
# Replicate exact production PcmAudio acceptance, not a pronunciation assessment.
accepted=bool(finite and 0<pcm.size<=a.sample_rate*90 and np.any(np.round(np.clip(pcm,-1,1)*32767)!=0))
print(f"{name}: samples={pcm.size}, finite={finite}, RMS={rms:.6f}, peak={peak:.6f}, callback_samples={sum(n for n,_ in events)}, pcm_accepted={accepted}, elapsed={time.monotonic()-start:.3f}s",flush=True)
sys.exit(0 if accepted else 2)
