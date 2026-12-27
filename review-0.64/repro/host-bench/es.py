from lib import *
X=["Ana cerró la puerta despacio y se quedó escuchando la lluvia en el patio.","No quería despertar a los niños, pero necesitaba encontrar la carta antes del amanecer.","El tren salió con veinte minutos de retraso y nadie en el andén pareció sorprenderse.","Mi abuelo decía que los libros se leen dos veces: una con los ojos y otra con la memoria.","¿Por qué no me lo dijiste ayer, cuando todavía podíamos hacer algo?","La ciudad había cambiado mucho, aunque el olor del café seguía siendo el mismo en cada esquina.","Cuando llegó a casa, encendió la lámpara, dejó las llaves sobre la mesa y empezó a escribir.","Los vecinos hablaban en voz baja, como si temieran que alguien pudiera oírlos desde la calle."]
t=tts();r=rec('es');T=H=Z=0
for x in X:
 a,_=synth(t,x,cfg('es'));k,d,n,tx=align(r,x,a);w=len(re.findall(r"\w+",x));T+=w;H+=len(k);Z+=not k;print(len(k),w,'|',tx)
print(f"RESULT modern es {H}/{T} = {100*H/T:.0f}% zero-mark clips {Z}/{len(X)}")
