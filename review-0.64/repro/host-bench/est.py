from lib import *
raw=open(S+'/corpus/1661.txt',encoding='utf-8').read().replace('\r','');ps=[re.sub(r'\s+',' ',p.replace('_','')).strip() for p in raw.split('\n\n')];ps=[p for p in ps[len(ps)//5:len(ps)*4//5] if 150<=len(p)<=900 and '[' not in p]
random.seed(21);t=tts();r=rec();E=[];W=[];t0=time.time()
for p in random.sample(ps,40):
 if time.time()-t0>70:break
 u,v=random.choice([tuple(map(int,z.split(','))) for z in j('chunk',b(p),'en').split()]);x=p[u:v]
 if len(x)<100:continue
 a,_=synth(t,x,cfg());k,d,n,_t=align(r,x,a)
 if not k:continue
 w=lambda s:sum(9 if c in '.!?' else 5 if c in ',;:—' else 1 for c in s);tot=w(x.rstrip('.!?”" '))+1
 e=[abs(w(x[:o])/tot*(n-.28)+.1-f/a.sample_rate) for o,f in k];E+=e;W.append(max(e))
E.sort();print(f"clips={len(W)} words={len(E)} |estimate - aligner| median={E[len(E)//2]:.2f}s p90={E[int(len(E)*.9)]:.2f}s max={E[-1]:.2f}s within 0.75s={100*sum(x<=.75 for x in E)/len(E):.0f}%")
