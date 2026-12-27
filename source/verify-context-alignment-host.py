"""Verify exported, actual offline TTS/ASR + production Java timed source mapper."""
import pathlib, time, numpy as np, tempfile, subprocess, base64, re
import sherpa_onnx as s
root=pathlib.Path(__file__).resolve().parent
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
asr=root/"readium-probe/app/src/main/assets/quiet-alignment-whisper-tiny"
src=root/"readium-probe/app/src/main/java/com/quietpixel/readiumlab"
jdk=root/"toolchain/jdk/bin"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
with tempfile.TemporaryDirectory() as cls:
 subprocess.run([str(jdk/"javac"),"--release","17","-d",cls,str(src/"PcmAudio.java"),str(src/"SpeechAlignment.java"),str(root/"host-probes/SpeechAlignmentProbe.java"),str(root/"host-probes/SpeechEdgeProbe.java")],check=True)
 def java(k,args,input):return subprocess.check_output([str(jdk/"java"),"-cp",cls,"com.quietpixel.readiumlab."+k]+args,input=input)
 def b64(x):return base64.b64encode(x.encode()).decode()
 for lang,phrase,target in [
 ("en","The traveler carried a small letter in his pocket, but when he reached the station he discovered that the person waiting for him had already read the letter and knew exactly why he had come.","the station"),
 ("es","El viajero llevaba una carta en el bolsillo, pero cuando llegó a la estación descubrió que la persona que lo esperaba ya había leído la carta y sabía exactamente por qué había venido.","la estación"),
 ("en","Before the morning train arrived, the woman looked across the platform and noticed a familiar face. She smiled, but the stranger turned away and disappeared into the crowd. She waited through the next announcement, wondering whether she should follow him, or whether it was better to stay where she was until someone came to find her.","She waited")]:
  cfg=s.GenerationConfig();cfg.sid=0;cfg.speed=1;cfg.num_steps=8;cfg.extra={"lang":lang,"max_len":"500","seed":"2027"}
  t=time.monotonic();callbacks=[];a=tts.generate(phrase,cfg,lambda samples,p:callbacks.append(len(samples)) or 1);synth=time.monotonic()-t
  rate=a.sample_rate
  pcm=np.frombuffer(java("SpeechEdgeProbe",[str(rate),b64(phrase)],np.asarray(a.samples,dtype="<f4").tobytes()),dtype="<i2")
  rec=s.OfflineRecognizer.from_whisper(str(asr/"tiny-encoder.int8.onnx"),str(asr/"tiny-decoder.int8.onnx"),str(asr/"tiny-tokens.txt"),language=lang,num_threads=2,enable_token_timestamps=True)
  st=rec.create_stream();st.accept_waveform(rate,pcm.astype(np.float32)/32768)
  t=time.monotonic();rec.decode_stream(st);decode=time.monotonic()-t
  paired="\n".join(f"{x}\t{b64(y)}" for x,y in zip(st.result.timestamps,st.result.tokens))
  out=java("SpeechAlignmentProbe",[],f"{b64(phrase)}\n{rate}\n{len(pcm)}\n{paired}\n".encode()).decode()
  marks=[tuple(map(int,l.split("\t"))) for l in out.splitlines()]
  exact=phrase.index(target);cut=next((m for m in marks if m[0]==exact),None)
  print(f"{lang}: {len(phrase)} chars, synthesis callbacks={len(callbacks)}, {len(pcm)/rate:.2f}s actual trimmed audio; generation {synth:.2f}s, exact timing decode {decode:.2f}s, {len(marks)} verified source word marks, target {target!r} frame={None if not cut else cut[2]}, seconds={None if not cut else round(cut[2]/rate,2)}",flush=True)
  print("RECOGNIZED",st.result.text,"\nALIGNED",[(phrase[x:y],round(f/rate,2)) for x,y,f in marks],flush=True)
  print("quality gate",len(callbacks)==1 and len(marks)>=len(re.findall(r"\w+",phrase))*.85 and cut is not None,flush=True)
