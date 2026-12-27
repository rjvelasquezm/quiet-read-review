"""Real Chromium with pinned Readium 3.4 CSS and exact native synthetic EPUB.
Independent oracle actually scrolls the page and measures the first visible word.
No Android claim; exercise geometry including fractional DPR and nonzero offset."""
from pathlib import Path
import json, zipfile, base64, re, shutil, time
from playwright.sync_api import sync_playwright
root=Path(__file__).resolve().parent
source=root/"readium-probe/app/src/main/java/com/quietpixel/readiumlab/PageNarrationAnchor.kt"
source_text=source.read_text()
helpers=source_text.split('private val domHelpers="""',1)[1].split('"""',1)[0]
section=source_text.split("private suspend fun once(",1)[1]
page_script=section.split('val script="""',1)[1].split('"""',1)[0].replace("$domHelpers",helpers)
visible_script=source_text.split("suspend fun visible(",1)[1].split('val script="""',1)[1].split('"""',1)[0].replace("$domHelpers",helpers)
previous=root.parent/"Quiet-Read-0.61-page-clock-lab-source.zip"
old_script=None
if previous.exists():
 with zipfile.ZipFile(previous) as z:
  old=z.read("readium-probe/app/src/main/java/com/quietpixel/readiumlab/PageNarrationAnchor.kt").decode()
 old_script=old.split("suspend fun read(nav:",1)[1].split('val script="""',1)[1].split('"""',1)[0].replace("${'$'}page","0").replace("$page","0")
aar=next((root/"toolchain/gradle-home").rglob("readium-navigator-3.4.0.aar"),root/"host-cft/readium-navigator-3.4.0.aar")
with zipfile.ZipFile(aar) as z:
 before=z.read("assets/readium/readium-css/ReadiumCSS-before.css").decode()
 after=z.read("assets/readium/readium-css/ReadiumCSS-after.css").decode()
with zipfile.ZipFile(root/"readium-probe/app/src/debug/assets/fidelity.epub") as z:
 content=z.read("OEBPS/next.xhtml").decode()
body=content.split("<body>",1)[1].split("</body>",1)[0]
font=root/"readium-probe/app/src/main/assets/fonts/Literata.ttf"
if not font.exists(): font=next((root/"readium-probe/app/src/main/assets").rglob("Literata.ttf"))
font64=base64.b64encode(font.read_bytes()).decode()
oracle=r"""()=>{let tw=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),n,r=document.createRange();while(n=tw.nextNode()){const txt=n.textContent||'',p=n.parentElement;if(!p||p.closest('script,style,noscript,svg,math,textarea'))continue;for(const w of txt.matchAll(/\S+/g)){r.setStart(n,w.index);r.setEnd(n,w.index+w[0].length);if([...r.getClientRects()].some(a=>a.width>0&&a.height>0&&a.left>=-1&&a.right<=window.innerWidth+1&&a.top>=-1&&a.bottom<=window.innerHeight+1))return w[0];}}return null;}"""
def check_layout(browser,width,height,dpr,scale,offset):
  page=browser.new_page(viewport={"width":width,"height":height},device_scale_factor=dpr)
  step=round(width*dpr)/dpr
  html=f'''<html lang="en" style="--RS__viewportWidth:{step}px;--USER__view:readium-paged-on;--USER__fontSize:{scale}%;--USER__fontFamily:QuietLiterata;--USER__font:readium-font-on;--USER__advanced:readium-advanced-on;--USER__lineHeight:1.5;--USER__pageMargins:1.1;--USER__paraSpacing:0.6em">
    <head><style>{before}</style><style>{after}</style><style>@font-face{{font-family:QuietLiterata;src:url(data:font/ttf;base64,{font64}) format("truetype")}} h1,p{{font-family:QuietLiterata}}</style></head><body>{body}</body></html>'''
  page.set_content(html)
  page.evaluate("document.fonts.ready")
  page.evaluate("(native)=>{window.Android={getViewportWidth:()=>native}}",round(width*dpr))
  page.evaluate("(offset)=>window.scrollTo(offset,0)",offset)
  original=page.evaluate("window.scrollX")
  snapshot=json.loads(page.evaluate(page_script.replace("$page","0").replace("$future","true")))
  print("fixture", width,height,dpr,scale,"x",original,"stride",snapshot["stride"],"shifts",snapshot["shifts"],"anchors",[(p["page"],p["quote"]) for p in snapshot["points"]])
  assert snapshot["points"],snapshot
  if old_script:
   old=json.loads(page.evaluate(old_script))
   print("prior center/binary prediction",[(x["page"],x["quote"]) for x in old])
  for p in snapshot["points"]:
    delta=snapshot["shifts"][p["page"]]
    page.evaluate("(x)=>window.scrollTo(x,0)",original+delta)
    visible=page.evaluate(oracle)
    assert visible==p["quote"].split()[0], (visible,p,snapshot)
    fresh=json.loads(page.evaluate(page_script.replace("$page",str(p["page"])).replace("$future","true")))
    assert fresh["points"][0]["quote"]==p["quote"],(fresh,p)
  page.close()
def check_vertical(browser):
 page=browser.new_page(viewport={"width":411,"height":760},device_scale_factor=2.625)
 html=f"""<html lang='en' style='--USER__view:readium-scroll-on;--USER__fontSize:130%;--USER__fontFamily:QuietLiterata;--USER__font:readium-font-on;--USER__advanced:readium-advanced-on;--USER__lineHeight:1.5;--USER__pageMargins:1.1;--USER__paraSpacing:0.6em'><head><style>{before}</style><style>{after}</style><style>@font-face{{font-family:QuietLiterata;src:url(data:font/ttf;base64,{font64}) format("truetype")}}h1,p{{font-family:QuietLiterata}}</style></head><body>{body}</body></html>"""
 page.set_content(html);page.evaluate("document.fonts.ready")
 # Native captured start is shift zero; actual vertical scrolling never requires a paginated snap.
 page.evaluate("()=>{window.Android={getViewportWidth:()=>1080}}")
 seen=[]
 for y in [0,300,700,1100,1450]:
  page.evaluate("(y)=>window.scrollTo(0,y)",y)
  actual_y=page.evaluate("window.scrollY")
  snapshot=json.loads(page.evaluate(page_script.replace("$page","0").replace("$future","false")))
  actual=page.evaluate(oracle)
  assert snapshot["verticalOffset"]==actual_y
  assert snapshot["points"] and snapshot["points"][0]["quote"].split()[0]==actual,(y,actual,snapshot)
  assert snapshot["shifts"]==[0]
  seen.append(actual)
  print("silent scroll y=",actual_y,"Listen target=",snapshot["points"][0]["quote"],"independent visible first word=",actual)
 assert len(set(seen))>=3,seen
 page.close()
def snapshot(page,index=0,future=False):
 return json.loads(page.evaluate(page_script.replace("$page",str(index)).replace("$future",str(future).lower())))
def verify_visible(page,quote,selector=""):
 return page.evaluate(visible_script.replace("$quoted",json.dumps(quote)).replace("$supplied",json.dumps(selector)))
def vertical_fixture(browser,content,extra_style=""):
 page=browser.new_page(viewport={"width":411,"height":760},device_scale_factor=2.625)
 html=f"""<html lang='en' style='--USER__view:readium-scroll-on;--USER__fontSize:130%;--USER__fontFamily:QuietLiterata;--USER__font:readium-font-on;--USER__advanced:readium-advanced-on;--USER__lineHeight:1.5;--USER__pageMargins:1.1;--USER__paraSpacing:0.6em'><head><style>{before}</style><style>{after}</style><style>@font-face{{font-family:QuietLiterata;src:url(data:font/ttf;base64,{font64}) format("truetype")}}p{{font-family:QuietLiterata}}{extra_style}</style></head><body>{content}</body></html>"""
 page.set_content(html);page.evaluate("document.fonts.ready")
 page.evaluate("()=>{window.Android={getViewportWidth:()=>1080}}")
 return page
def align_target(page,selector,word):
 # Independent known-position oracle: resolve the known fixture DOM text node
 # and scroll to the top edge of its physically rendered word. The previous
 # paragraph/line must be above the window, not merely a predicted page index.
 result=page.evaluate("""({selector,word})=>{
   const n=document.querySelector(selector).firstChild,t=n.textContent,at=t.indexOf(word);
   if(at<0)throw Error('fixture marker missing');
   const r=document.createRange();r.setStart(n,at);r.setEnd(n,at+word.length);
   const y=r.getBoundingClientRect().top+scrollY;
   window.scrollTo(0,Math.max(0,Math.floor(y)-1));
   const box=r.getBoundingClientRect();
   return {at,top:box.top,bottom:box.bottom,scrollY};
 }""",{"selector":selector,"word":word})
 assert result["top"]>=-1 and result["bottom"]<=760,result
 return result
def check_late_chapter(browser):
 # More than the old 6,000-node cap; exact mid-resource block, no guessed
 # fallback to the beginning of a chapter.
 filler="".join(f"<p>Earlier paragraph number {i} is not the selected passage.</p>" for i in range(6200))
 page=vertical_fixture(browser,filler+"<p id='late'>Viewport sentinel arrives after thousands of authored paragraphs.</p><p>Following body prose.</p>"+"<p>Remaining fixture material.</p>"*25)
 physical=align_target(page,"#late","Viewport")
 start=time.monotonic();out=snapshot(page,999);elapsed=time.monotonic()-start
 assert out["points"],(physical,out)
 p=out["points"][0]
 assert p["page"]==999 and p["quote"]=="Viewport sentinel arrives after",p
 assert page.evaluate("(selector)=>document.querySelector(selector).id",p["selector"])=="late",p
 assert verify_visible(page,"Viewport sentinel arrives after",p["selector"]) is True
 assert verify_visible(page,"Viewport sentinel arrives after") is True
 print("long chapter",6200,"prefix paragraphs",round(elapsed*1000),"ms",p["quote"])
 page.close()
def check_long_node(browser):
 # One DOM Text node; the intended start is past the old 18,000-word
 # ceiling. A line break is authored whitespace in this long-form verse.
 lead="earlier words remain before the narration point;\n"*3005
 signal="UniqueLateWord marks this passage exactly."
 body=f"<p id='long'>{lead}{signal}\n"+"remaining fixture lines keep the viewport scrollable.\n"*25+"</p>"
 page=vertical_fixture(browser,body,"#long{white-space:pre-wrap}")
 physical=align_target(page,"#long","UniqueLateWord")
 assert physical["at"]>100000,physical
 assert len(lead.split())>18000
 start=time.monotonic();out=snapshot(page);elapsed=time.monotonic()-start
 assert out["points"],(physical,out)
 p=out["points"][0]
 assert p["quote"]=="UniqueLateWord marks this passage" and p["before"].endswith("point;\n"),p
 assert page.evaluate("(selector)=>document.querySelector(selector).id",p["selector"])=="long",p
 assert verify_visible(page,"UniqueLateWord marks this passage",p["selector"]) is True
 print("long single text node",len(lead.split()),"prefix words",round(elapsed*1000),"ms",p["quote"])
 page.close()
def check_inline_notes(browser):
 # Prose encloses explicit EPUB and ARIA note boundaries. The note label
 # must not be mistaken for a sentence, and a quote cannot stitch words over
 # a note or cross language/block boundaries. Ordinary inline markup stays.
 page=vertical_fixture(browser,"""
 <p id='lead'><em>Cross</em>word survives <a epub:type='noteref' href='#note'><sup>77</sup></a> after the reference without reading the note.</p>
 <p id='inline'>Before note boundary. <span role='doc-footnote'>Nonprose inserted footnote explanation</span> Actual continuation is anchored independently.</p>
 <p id='far'><a epub:type='noteref' href='#note'>NOTEONLY</a> After note the story resumes.</p>
 <aside id='note' epub:type='footnote'><p>Not a main narration anchor.</p></aside>
 <p id='next'>The next ordinary paragraph remains visible.</p>"""+"<p>Following body prose for scrolling.</p>"*25)
 out=snapshot(page)
 assert out["points"][0]["quote"]=="Crossword survives",out
 assert verify_visible(page,"Crossword survives",out["points"][0]["selector"]) is True
 assert verify_visible(page,"Crossword survives 77 after",out["points"][0]["selector"]) is False
 physical=align_target(page,"#inline","Before")
 out=snapshot(page)
 p=out["points"][0]
 assert p["quote"]=="Before note boundary." and "Nonprose" not in p["after"],(physical,p)
 assert verify_visible(page,"Nonprose inserted footnote explanation",p["selector"]) is False
 # Actual DOM text following note: start of a line positioned independently.
 page.evaluate("""()=>{const e=document.querySelector('#far'),r=document.createRange();
  r.selectNodeContents(e.firstChild);window.scrollTo(0,Math.max(0,Math.floor(r.getBoundingClientRect().top+scrollY)-1));}""")
 out=snapshot(page);p=out["points"][0]
 assert p["quote"]=="After note the story",p
 assert p["before"].strip()=="" and "NOTEONLY" not in p["before"],p
 assert verify_visible(page,"NOTEONLY",p["selector"]) is False
 # Scroll to physical note body; it must never own the speech start.
 page.evaluate("""()=>{const e=document.querySelector('#note p'),r=document.createRange();
  r.selectNodeContents(e);window.scrollTo(0,Math.max(0,Math.floor(r.getBoundingClientRect().top+scrollY)-1));}""")
 out=snapshot(page);p=out["points"][0]
 assert p["quote"]=="The next ordinary paragraph",p
 print("inline notes and split inline word",p["quote"])
 page.close()

def check_review_markup(browser):
 # Assertions use rendered content and independent authored expected start;
 # the original review's intentionally bad quotes are not supplied as inputs.
 cases=[
  ('heading','<h2>Chapter One<br/>The Boy at the Gate</h2><p>Text follows here.</p>',"Chapter One"),
  ('short line','<h2>I<br/>The Boy at the Gate</h2><p>Text follows here.</p>',"I"),
  ('verse','<p>Nevermore.<br/>And the raven, never flitting,<br/>still is sitting</p>',"Nevermore."),
  ('scene break','<p>* * *</p><p>He woke before the bell had finished ringing.</p>',"He woke before the"),
  ('language','<p><i lang="fr" xml:lang="fr">Bonjour,</i> said the old man, and closed the door.</p>',"Bonjour,"),
  ('drop cap','<p><span style="float:left;font-size:3em">T</span>he traveler arrived at dawn.</p>',"The traveler arrived at"),
  ('image only','<div style="height:1000px"><img alt="Cover" src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" style="width:300px;height:500px"/></div><p>Readable prose follows the image.</p>',None)
 ]
 failures=[]
 for name,markup,expected in cases:
  page=vertical_fixture(browser,markup)
  result=snapshot(page);points=result["points"]
  got=points[0]["quote"] if points else None
  print("review markup",name,repr(got))
  if got!=expected: failures.append((name,expected,got))
  if expected is None:
   assert not result["readableIntersection"],result
  else:
   assert result["readableIntersection"],result
   assert verify_visible(page,expected,points[0]["selector"]) is True,(name,points)
   assert points[0]["startFromResourceBeginning"]==(name in ("heading","short line","verse")),points
  if name=="image only":
   # The next readable word is physically out of the first viewport.
   assert page.evaluate("document.querySelector('p').getBoundingClientRect().top")>=760
   page.evaluate("window.scrollTo(0,document.scrollingElement.scrollHeight)")
   assert snapshot(page)["points"][0]["quote"]=="Readable prose follows the"
  page.close()
 assert not failures,failures
 # No fully visible word, but visible letters remain: not an empty page.
 page=vertical_fixture(browser,"<p id='wide'>UnbreakableOversizedWord</p>",
     "#wide{font-size:200px!important;white-space:nowrap!important}")
 clipped=snapshot(page)
 assert not clipped["points"] and clipped["readableIntersection"],clipped
 page.close()
 # Later multi-line block must retain a scoped selector, not force a full
 # resource scan. Place its first line at the physical viewport top.
 page=vertical_fixture(browser,"<p>Earlier authored text.</p>"*30+
     "<h2 id='later'>Chapter Two<br/>Another Line</h2>"+"<p>Following text.</p>"*25)
 align_target(page,"#later","Chapter")
 later=snapshot(page)["points"][0]
 assert later["quote"]=="Chapter Two" and not later["startFromResourceBeginning"],later
 page.close()

with sync_playwright() as p:
 bundled=root/"host-cft/chrome-headless-shell-linux64/chrome-headless-shell"
 executable=str(bundled) if bundled.exists() else shutil.which("chromium")
 browser=p.chromium.launch(executable_path=executable,headless=True,args=["--no-sandbox"])
 for cfg in [(411,760,2.625,100,0),(411,760,2.625,130,0),(411,760,2.625,160,0),(411,760,2.625,130,420),(411,630,2.625,147,380),(393,730,2.75,130,0)]:
  check_layout(browser,*cfg)
 check_vertical(browser)
 check_late_chapter(browser)
 check_long_node(browser)
 check_inline_notes(browser)
 check_review_markup(browser)
 browser.close()
 print("PASS vertical and paginated viewport geometry, long chapter and long-node offsets, explicit inline note boundaries and split inline text")
