"""Illustrative design study, not a screenshot or simulated Android run."""
from PIL import Image,ImageFont,ImageDraw
from pathlib import Path
S=2; W=393; H=852
base=Path('readium-probe/app/src/main/assets/fonts')
def font(name,size,weight=400,opsz=18):
    f=ImageFont.truetype(str(base/name),round(size*S))
    try:
        axes=f.get_variation_axes()
        vals=[]
        for a in axes:
            name=a['name'].decode().lower()
            vals.append(max(a['minimum'],min(a['maximum'],opsz if 'optical' in name else weight if 'weight' in name else a['default'])))
        f.set_variation_by_axes(vals)
    except Exception:pass
    return f
def rgb(s):return tuple(bytes.fromhex(s))
paper=dict(back='faf4e8',ink='121212',muted='5d574e',rule='dbd2c0',highlight='bfc5b5')
night=dict(back='000000',ink='fefefe',muted='bdbdbd',rule='353535',highlight='535854')
def draw_screen(mode,palette,face='Literata.ttf'):
    im=Image.new('RGB',(W*S,H*S),rgb(palette['back']));d=ImageDraw.Draw(im)
    def text(x,y,t,n=14,col='ink',fname='Atkinson.ttf',weight=400,anchor=None):
        d.text((round(x*S),round(y*S)),t,font=font(fname,n,weight),fill=rgb(palette[col]),anchor=anchor)
    def line(x1,y1,x2,y2,col='rule'):
        d.line((x1*S,y1*S,x2*S,y2*S),fill=rgb(palette[col]),width=S)
    def box(x1,y1,x2,y2,col):
        d.rectangle((x1*S,y1*S,x2*S,y2*S),fill=rgb(palette[col]))
    def para(t,y,n=19,italic=False,highlight=False):
        fname=face if not italic else face.replace('.ttf','-Italic.ttf')
        f=font(fname,n);words=t.split();row='';rows=[]
        for w in words:
            cand=(row+' '+w).strip()
            if d.textlength(cand,font=f)>337*S and row:rows.append(row);row=w
            else:row=cand
        if row:rows.append(row)
        for r in rows:
            if highlight:
                length=d.textlength(r,font=f)/S
                if r.endswith(' That'):
                    length=d.textlength(r.removesuffix(' That'),font=f)/S
                if r != 'distinction mattered.':
                    box(28,y+3,28+length+2,y+29,'highlight')
            text(28,y,r,n,fname=fname);y+=31
        return y+13
    text(22,10,'7:12',14,weight=600)
    # Draw platform-style indicators and menu dots, not unsupported font glyphs.
    ink=rgb(palette['ink'])
    for i,h in enumerate([3,5,8,11]):
        d.rectangle(((332+i*4)*S,(23-h)*S,(334+i*4)*S,23*S),fill=ink)
    d.rounded_rectangle((352*S,12*S,374*S,23*S),radius=2*S,outline=ink,width=S)
    d.rectangle((354*S,14*S,369*S,21*S),fill=ink);d.rectangle((375*S,15*S,377*S,20*S),fill=ink)
    text(16,43,'A Laboratory of…',14,weight=600)
    text(273,43,'Listen' if mode=='read' else 'Audio only' if mode=='immersive' else 'Read along',13,anchor='ma')
    text(331,43,'Aa',15,weight=600,anchor='ma')
    for yy in [44,49,54]:
        d.ellipse(((375-1.2)*S,(yy-1.2)*S,(375+1.2)*S,(yy+1.2)*S),fill=ink)
    line(0,75,W,75)
    if mode!='listen':
        text(28,104,'The wager',30,fname=face,weight=600)
        y=161
        y=para('A trader described the investment as unlikely, not impossible. That distinction mattered.',y,highlight=mode=='immersive')
        y=para('The bet depended on two possibilities. ¹ Below is the full set of estimates.',y)
        text(28,y+2,'Table 1. Two estimates',13,'muted');y+=30
        for x,t in [(28,'Scenario'),(221,'Chance'),(364,'Payoff')]:
            text(x,y,t,14,weight=600,anchor='ra' if x>28 else None)
        y+=28;line(28,y,365,y);y+=10
        for row in [('Success','20%','$800'),('Failure','80%','−$100')]:
            text(28,y,row[0],16,fname=face);text(221,y,row[1],16,fname=face,anchor='ra');text(364,y,row[2],16,fname=face,anchor='ra');y+=32
        line(28,y,365,y);y+=25
        # Faithfully illustrate the existing fixture's original two vertical bars, not a replacement chart.
        xoff=112; chartw=169; scale=chartw/300; charttop=y
        d.rectangle((xoff*S,charttop*S,(xoff+chartw)*S,(charttop+180*scale)*S),fill=(238,230,214))
        for bx,top in [(60,110),(175,20)]:
            d.rectangle(((xoff+bx*scale)*S,(charttop+top*scale)*S,(xoff+(bx+60)*scale)*S,(charttop+140*scale)*S),fill=(66,82,70))
        text(xoff+60*scale,charttop+145*scale,'20%',11)
        text(xoff+175*scale,charttop+145*scale,'80%',11)
        y+=180*scale+10
        text(28,y+5,'Figure 1. Two possible outcomes.',13,'muted');y+=34
        y=para('The simplified expected value is 0.2 × 800 − 0.8 × 100 = 80, before other costs.',y)
    else:
        for i,t in enumerate(['A trader described the','investment as unlikely,','not impossible.']):
            text(W/2,310+i*40,t,24,fname=face,anchor='ma')
    if mode!='read':
        line(0,H-79,W,H-79)
        for x,label in [(49,'‹'),(147,'Pause'),(245,'›'),(344,'Read')]:
            text(x,H-62,label,16,anchor='ma')
    d.rounded_rectangle((153*S,(H-16)*S,240*S,(H-12)*S),radius=3*S,fill=rgb(palette['muted']))
    return im
canvas=Image.new('RGB',((W*3+100)*S,(H+100)*S),(227,225,219));d=ImageDraw.Draw(canvas)
for i,(mode,pal,cap) in enumerate([('read',paper,'01  Silent reading'),('immersive',paper,'02  Read along'),('listen',night,'03  Audio only · night')]):
    x=(25+i*(W+25))*S
    canvas.paste(draw_screen(mode,pal),(x,55*S))
    d.text((x,25*S),cap,font=font('Atkinson.ttf',16,600),fill=(40,40,36))
d.text((25*S,(H+68)*S),'Quiet Read  •  design study, not a handset screenshot',font=font('Atkinson.ttf',13),fill=(65,65,61))
canvas.save('Quiet-Read-design-study.png')
