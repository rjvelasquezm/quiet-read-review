from lib import *
T="The harbour was quiet when the first boats came home, and nobody on the wall spoke or waved to them. Anna counted the lanterns one by one until the last, and then she counted them again. There should have been nine, but she saw only eight. Her brother stood beside her and said the number aloud, as if it might change. Then the ninth light rose slowly behind the breakwater, and the whole wall breathed out at once."
t=tts();r=rec();synth(t,"Warm up sentence.",cfg());align(r,"Warm up sentence.",synth(t,"Warm up sentence.",cfg())[0])
print('chars audio synth8 align total  | synth5 synth3')
for x in ["Yes.","Nobody on the wall spoke.",T[:53]+'.',T[:100],T[:188],T[:294],T]:
 v=[];
 for _ in range(2):
  a,q=synth(t,x,cfg());k,d,n,tx=align(r,x,a);v.append((q,d))
 q=min(z[0] for z in v);d=min(z[1] for z in v);q5=synth(t,x,cfg(steps=5))[1];q3=synth(t,x,cfg(steps=3))[1]
 print(f"{len(x):4d} {n:6.1f}s {q:6.2f} {d:6.2f} {q+d:6.2f} | {q5:5.2f} {q3:5.2f}",flush=True)
c=[]
_,full=synth(t,T[:294],cfg());a,q=synth(t,T[:294],cfg(),lambda *_:(c.append(time.monotonic()),0)[1])
print(f"cancel requested before generation starts: full run {full:.2f}s, cancelled run returned after {q:.2f}s, callbacks={len(c)}")
