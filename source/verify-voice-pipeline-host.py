#!/usr/bin/env python3
"""Actual bundled-model host output through production Java segmentation/PCM.
Linux x86-64 Python 3.12, pinned official wheels, restored JDK/model assets.
No network calls, no user book, no audio retained or device playback asserted.
"""
import pathlib, subprocess, tempfile, base64, time, sys
import numpy as np
import sherpa_onnx as s
import importlib.metadata
root=pathlib.Path(__file__).resolve().parent
src=root/"readium-probe/app/src/main/java/com/quietpixel/readiumlab"
model=root/"readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
jdk=root/"toolchain/jdk/bin"
assert importlib.metadata.version("sherpa-onnx")==importlib.metadata.version("sherpa-onnx-core")=="2.0.4"
files=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
def strip_layout_space(text):
    return "".join(x for x in text if not x.isspace() and x!="\u200b")
with tempfile.TemporaryDirectory() as classes:
    subprocess.run([str(jdk/"javac"),"--release","17","-d",classes,str(src/"SpeechSegments.java"),str(src/"PcmAudio.java"),str(root/"host-probes/SpeechPipelineProbe.java")],check=True)
    java=[str(jdk/"java"),"-cp",classes,"com.quietpixel.readiumlab.SpeechPipelineProbe"]
    def split(text):
        out=subprocess.check_output(java+["split"],input=text.encode())
        return [(int(a),int(b),base64.b64decode(c).decode()) for a,b,c in [line.split("\t") for line in out.decode().splitlines()]]
    for ornamental in ["***","• • •","⁂","\u00a0\u202f"]:
        assert split(ornamental)==[]
    tts=s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(str(model/f) for f in files)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
    cases={
      "long_url":("en","https://example.org/reading/"+"".join(f"chapter-{i}/" for i in range(1,47))),
      "unicode_spacing":("es",("Una\u00a0página\u202ftranquila\u2007puede\u200bcontener una idea que transforma el pensamiento. ")*8),
      "short_finance":("en","The table lists 12.5%, −$100.50 and €25."),
    }
    if set(sys.argv[1:])-set(cases):raise ValueError("Unknown pipeline case")
    checked=0
    for name,(lang,source) in cases.items():
        if len(sys.argv)>1 and name not in sys.argv[1:]:continue
        segments=split(source)
        assert strip_layout_space("".join(t for _,_,t in segments))==strip_layout_space(source)
        assert segments and (len(segments)>1 if name!="short_finance" else len(segments)==1)
        for i,(a,b,t) in enumerate(segments):
            assert 0<b-a<=460
            if name=="long_url":assert b-a<=180
            cfg=s.GenerationConfig();cfg.sid=0;cfg.speed=1;cfg.num_steps=8;cfg.extra={"lang":lang}
            start=time.monotonic();events=[]
            result=tts.generate(t,cfg,lambda x,p:(events.append(len(x)) or 1))
            pcm=np.asarray(result.samples,dtype="<f4")
            assert result.sample_rate==tts.sample_rate==44100
            assert events and sum(events)>0
            converted=subprocess.check_output(java+["pcm",str(result.sample_rate)],input=pcm.tobytes())
            frames,peak=map(int,converted.decode().split())
            assert frames==pcm.size and peak>0
            print(f"{name} segment={i+1}/{len(segments)} utf16={b-a} frames={frames} peakPCM16={peak} duration={frames/44100:.3f}s elapsed={time.monotonic()-start:.3f}s",flush=True)
            checked+=1
    print(f"PASS: 4 ornamental inputs produce no segments; {checked} exact-source segments passed native generation and production Java PCM16 conversion.",flush=True)
