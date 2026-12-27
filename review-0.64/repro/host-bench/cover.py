from lib import *
lang,file,N=sys.argv[1],sys.argv[2],int(sys.argv[3]);random.seed(7)
raw=open(S+'/corpus/'+file+'.txt',encoding='utf-8').read().replace('\r','')
ps=[re.sub(r'\s+',' ',p.replace('_','')).strip() for p in raw.split('\n\n')];ps=ps[len(ps)//5:len(ps)*4//5]
ps=[p for p in ps if 60<=len(p)<=1200 and p[-1] in '.!?”"»' and '[' not in p]
t=tts();r=rec(lang);tot=hit=zero=0;n=0
for p in random.sample(ps,min(len(ps),N*2)):
 ch=[tuple(map(int,z.split(','))) for z in j('chunk',b(p),lang).split()]
 if not ch:continue
 u,v=random.choice(ch);x=p[u:v];a,q=synth(t,x,cfg(lang));k,d,sec,tx=align(r,x,a)
 w=[m.start() for m in re.finditer(r"[^\W_]+(?:['’][^\W_]+)*",x)];ks={z[0] for z in k};h=sum(z in ks for z in w)
 tot+=len(w);hit+=h;zero+=not k;n+=1
 print(f"{len(x):3d}ch {sec:5.1f}s synth{q:5.1f} align{d:5.1f} marks {h}/{len(w)}",'' if h==len(w) else 'MISSED: '+' '.join(x[z:].split()[0] for z in w if z not in ks)[:150],flush=True)
 if n>=N:break
print(f"RESULT {lang} clips={n} words={tot} marked={hit} ({100*hit/tot:.1f}%) clips with zero marks={zero}")
