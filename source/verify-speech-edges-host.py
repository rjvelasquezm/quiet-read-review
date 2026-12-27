"""Validate production Java PCM edge logic against actual offline speech, synthetic text only."""
import pathlib, subprocess, base64, tempfile
import numpy as np
import sherpa_onnx as s
root=pathlib.Path(__file__).resolve().parent
src=root/"readium-probe/app/src/main/java/com/quietpixel/readiumlab"
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
jdk=root/"toolchain/jdk/bin"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
def edges(pcm,rate):
 w=rate//100
 good=[i for i in range(0,len(pcm),w) if np.sqrt(np.mean(np.asarray(pcm[i:i+w],dtype=np.float64)**2))>=90]
 return good[0]/rate,(len(pcm)-min(len(pcm),good[-1]+w))/rate
with tempfile.TemporaryDirectory() as classes:
 subprocess.run([str(jdk/"javac"),"--release","17","-d",classes,str(src/"PcmAudio.java"),str(root/"host-probes/SpeechEdgeProbe.java")],check=True)
 tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
 for phrase in ["The traveler arrived at dawn.","She opened the letter.","It was a long day, and the rain had not stopped","when she came home and saw the garden.","The return"]:
  cfg=s.GenerationConfig();cfg.sid=0;cfg.speed=1;cfg.num_steps=8;cfg.extra={"lang":"en"}
  a=tts.generate(phrase,cfg,lambda _,__:1);rate=a.sample_rate
  f=np.asarray(a.samples,dtype="<f4")
  before=np.round(np.clip(f,-1,1)*32767).astype("<i2")
  out=np.frombuffer(subprocess.check_output([str(jdk/"java"),"-cp",classes,"com.quietpixel.readiumlab.SpeechEdgeProbe",str(rate),base64.b64encode(phrase.encode()).decode()],input=f.tobytes()),dtype="<i2")
  b,c=edges(before,rate),edges(out,rate)
  assert len(out)<=len(before) and c[0]>=.08 and c[1]>=.07
  print(f"{phrase}: {len(before)/rate:.3f}s -> {len(out)/rate:.3f}s, edges {b[0]:.3f}+{b[1]:.3f} -> {c[0]:.3f}+{c[1]:.3f}s",flush=True)
