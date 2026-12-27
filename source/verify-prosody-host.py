"""Compare full original authored context against 160-character fragments without changing words."""
import pathlib,time,numpy as np
import sherpa_onnx as s
root=pathlib.Path(__file__).resolve().parent
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
for lang,phrase in [
 ("en","The traveler carried a small letter in his pocket, but when he reached the station he discovered that the person waiting for him had already read the letter and knew exactly why he had come."),
 ("es","El viajero llevaba una carta en el bolsillo, pero cuando llegó a la estación descubrió que la persona que lo esperaba ya había leído la carta y sabía exactamente por qué había venido."),
 ("en","Before the morning train arrived, the woman looked across the platform and noticed a familiar face. She smiled, but the stranger turned away and disappeared into the crowd. She waited through the next announcement, wondering whether she should follow him, or whether it was better to stay where she was until someone came to find her.")]:
 cfg=s.GenerationConfig();cfg.sid=0;cfg.speed=1;cfg.num_steps=8;cfg.extra={"lang":lang,"max_len":"500","seed":"2027"}
 start=time.monotonic();cb=[]
 a=tts.generate(phrase,cfg,lambda samples,progress:cb.append((len(samples),progress)) or 1)
 elapsed=time.monotonic()-start
 print(lang,len(phrase),f"duration={len(a.samples)/a.sample_rate:.3f}s synth={elapsed:.3f}s RTF={elapsed/(len(a.samples)/a.sample_rate):.3f}",f"actual synthesis callbacks {cb}",flush=True)
