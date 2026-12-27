import {createRequire} from 'module';const require=createRequire('/');const {chromium}=require('playwright');import fs from 'fs';
const k=fs.readFileSync('/home/user/quiet-read-review/source/readium-probe/app/src/main/java/com/quietpixel/readiumlab/PageNarrationAnchor.kt','utf8');
const js=k.split('private suspend fun once(')[1].split('val script="""')[1].split('"""')[0].replaceAll('$page','0').replaceAll('$future','false');
const cases={
 'heading with <br/>':'<h2>Chapter One<br/>The Boy at the Gate</h2><p>Text follows here in the paragraph.</p>',
 'heading <br/>, no space, short':'<h2>I<br/>The Boy at the Gate</h2><p>Text follows here.</p>',
 'verse, short first line':'<p>Nevermore.<br/>\nAnd the raven, never flitting,<br/>\nstill is sitting</p>',
 'scene break first on page':'<p class="c">* * *</p><p>He woke before the bell had finished ringing.</p>',
 'image-only page':'<div><img alt="Cover" src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" style="width:300px;height:500px"/></div>',
 'foreign-language span':'<p><i lang="fr" xml:lang="fr">Bonjour,</i> said the old man, and closed the door.</p>',
 'drop cap':'<p><span style="float:left;font-size:3em">T</span>he traveler arrived at dawn.</p>'};
const br=await chromium.launch();const out=[];
for(const [n,h] of Object.entries(cases)){const p=await br.newPage({viewport:{width:411,height:760}});await p.setContent('<html lang="en"><body>'+h+'</body></html>');
 const raw=await p.evaluate(js);const o=JSON.parse(raw);out.push({n,h,pt:o.points[0]??null});console.log(n.padEnd(34),JSON.stringify(o.points[0]??null));await p.close();}
fs.writeFileSync('cases.json',JSON.stringify(out,null,1));await br.close();
