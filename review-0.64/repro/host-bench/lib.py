import subprocess,base64,time,re,random,sys,numpy as np,sherpa_onnx as s
S='/tmp/claude-0/s/219542452545/scratchpad'
m=S+'/build/readium-probe/app/src/main/assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/'
F=["duration_predictor.int8.onnx","text_encoder.int8.onnx","vector_estimator.int8.onnx","vocoder.int8.onnx","tts.json","unicode_indexer.bin","voice.bin"]
def tts():return s.OfflineTts(s.OfflineTtsConfig(s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(*(m+f for f in F)),num_threads=2,debug=False,provider="cpu"),max_num_sentences=1,silence_scale=.2))
def rec(lang='en',tail=-1):
 w=S+'/wha/tiny-';return s.OfflineRecognizer.from_whisper(w+'encoder.int8.onnx',w+'decoder.int8.onnx',w+'tokens.txt',language=lang,num_threads=2,enable_token_timestamps=True,tail_paddings=tail)
J=subprocess.Popen([S+'/build/toolchain/jdk/bin/java','-cp',S+'/bench/cls','com.quietpixel.readiumlab.Srv'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True)
b=lambda x:base64.b64encode(x.encode()).decode()
def j(*a):J.stdin.write('\t'.join(a)+'\n');J.stdin.flush();return J.stdout.readline().strip()
def cfg(lang='en',steps=8):
 c=s.GenerationConfig();c.sid=0;c.speed=1;c.num_steps=steps;c.extra={"lang":lang,"max_len":"500","seed":"2027"};return c
def synth(t,x,c,cb=None):
 q=time.monotonic();a=t.generate(x,c,cb or (lambda *_:1));return a,time.monotonic()-q
def align(r,x,a):
 f=S+'/bench/%d.f32'%id(r);np.asarray(a.samples,dtype='<f4').tofile(f);n=int(j('trim',f,str(a.sample_rate),b(x)))
 pcm=np.fromfile(f+'.s16',dtype='<i2').astype(np.float32)/32768
 q=time.monotonic();st=r.create_stream();st.accept_waveform(a.sample_rate,pcm);r.decode_stream(st);d=time.monotonic()-q
 res=st.result;o=j('map',b(x),str(a.sample_rate),str(n),','.join('x'+b(t) for t in res.tokens),','.join(map(str,res.timestamps)))
 return [tuple(map(int,z.split(','))) for z in o.split()],d,n/a.sample_rate,res.text
