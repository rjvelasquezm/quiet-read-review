#!/usr/bin/env python3
"""Exact pinned native Sherpa runtime and the bundled model assets. Synthetic text only."""
import pathlib,glob,json,math,time,struct,sys
import sherpa_onnx as s
root=pathlib.Path(__file__).resolve().parent.parent
paths=list((root/'readium-probe/app/src/main/assets').glob('sherpa-onnx-supertonic-3-tts-int8-*'))
assert len(paths)==1
model=paths[0]
names=['duration_predictor.int8.onnx','text_encoder.int8.onnx','vector_estimator.int8.onnx','vocoder.int8.onnx','tts.json','unicode_indexer.bin','voice.bin']
cfg=s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/n) for n in names)),num_threads=2,provider='cpu',debug=False),max_num_sentences=1,silence_scale=.2)
engine=s.OfflineTts(cfg)
expected=json.loads((model/'tts.json').read_text())['ae']['sample_rate']
print('engine sample_rate',engine.sample_rate,'metadata rate',expected,'speakers',engine.num_speakers,flush=True)
assert engine.sample_rate==expected==44100
for lang,phrase in [('en','A decision looks simple from a distance.'),('es','Una decisión parece sencilla desde lejos.')]:
    generation=s.GenerationConfig()
    generation.sid=0;generation.speed=1.0;generation.num_steps=8;generation.extra={'lang':lang}
    begin=time.monotonic()
    a=engine.generate(phrase,generation)
    samples=a.samples
    assert a.sample_rate==engine.sample_rate and 0<len(samples)<=90*a.sample_rate
    assert all(math.isfinite(v) for v in samples) and any(abs(v)>.00003 for v in samples)
    print(lang,'generated',len(samples),'samples at',a.sample_rate,'duration',round(len(samples)/a.sample_rate,3),'seconds, in',round(time.monotonic()-begin,3),'seconds',flush=True)
print('Actual native model returns 44.1 kHz; old 24 kHz assertion rejected both valid outputs. No Android audio output checked.')
