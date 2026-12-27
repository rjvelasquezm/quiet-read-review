"""Synthetic English and Spanish, long-context voice and separate offline token alignment."""
import pathlib, time, numpy as np
import sherpa_onnx as s
root=pathlib.Path(__file__).resolve().parent
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
asr=root/"host-alignment-smoke/export"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
for lang,phrase in [
 ("en","The traveler carried a small letter in his pocket, but when he reached the station he discovered that the person waiting for him had already read the letter and knew exactly why he had come."),
 ("es","El viajero llevaba una carta en el bolsillo, pero cuando llegó a la estación descubrió que la persona que lo esperaba ya había leído la carta y sabía exactamente por qué había venido."),
 ("en","Before the morning train arrived, the woman looked across the platform and noticed a familiar face. She smiled, but the stranger turned away and disappeared into the crowd.")]:
 cfg=s.GenerationConfig();cfg.sid=0;cfg.speed=1;cfg.num_steps=8;cfg.extra={"lang":lang}
 start=time.monotonic();a=tts.generate(phrase,cfg,lambda _,__:1);synth=time.monotonic()-start
 print(f"\n{lang}: duration {len(a.samples)/a.sample_rate:.3f}s, synth {synth:.3f}s; {phrase}",flush=True)
 start=time.monotonic()
 rec=s.OfflineRecognizer.from_whisper(str(asr/"tiny-encoder.int8.onnx"),str(asr/"tiny-decoder.int8.onnx"),str(asr/"tiny-tokens.txt"),language=lang,num_threads=2,enable_token_timestamps=True)
 print(f"ASR init {time.monotonic()-start:.3f}s",flush=True)
 st=rec.create_stream();st.accept_waveform(a.sample_rate,np.array(a.samples,dtype=np.float32))
 start=time.monotonic();rec.decode_stream(st)
 print("decode latency",time.monotonic()-start,"\nresult",st.result,flush=True)
 print("tokens",st.result.tokens,"\ntimestamps",st.result.timestamps,flush=True)
