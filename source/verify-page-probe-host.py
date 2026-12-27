"""Real Chromium with pinned Readium 3.4 CSS and exact native synthetic EPUB.
Independent oracle actually scrolls the page and measures the first visible word.
No Android claim; exercise geometry including fractional DPR and nonzero offset."""
from pathlib import Path
import json, zipfile, base64, re
from playwright.sync_api import sync_playwright
root=Path(__file__).resolve().parent
source=root/"readium-probe/app/src/main/java/com/quietpixel/readiumlab/PageNarrationAnchor.kt"
section=source.read_text().split("private suspend fun once(",1)[1]
page_script=section.split('val script="""',1)[1].split('"""',1)[0]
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
with sync_playwright() as p:
 browser=p.chromium.launch(executable_path=str(root/"host-cft/chrome-headless-shell-linux64/chrome-headless-shell"),headless=True,args=["--no-sandbox"])
 for cfg in [(411,760,2.625,100,0),(411,760,2.625,130,0),(411,760,2.625,160,0),(411,760,2.625,130,420),(411,630,2.625,147,380),(393,730,2.75,130,0)]:
  check_layout(browser,*cfg)
 check_vertical(browser)
 browser.close()
 print("PASS vertical silent-scroll Listen plus six realistic pinned Readium CSS viewport cases, including physical scroll, nonzero offset and fractional DPR")
