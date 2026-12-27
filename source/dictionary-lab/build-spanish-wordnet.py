#!/usr/bin/env python3
"""Build a Spanish lemma→synset overlay from the CC BY 3.0 MCR 3.0 dataset.
Official pinned OMW v1.4 source:
https://raw.githubusercontent.com/omwn/omw-data/v1.4/wns/mcr/wn-data-spa.tab
https://raw.githubusercontent.com/omwn/omw-data/v1.4/wns/mcr/LICENSE
No generated definitions. English glosses remain in the separate Princeton database.
"""
import hashlib,pathlib,sqlite3,sys,unicodedata
root=pathlib.Path(__file__).resolve().parent.parent
data=pathlib.Path(sys.argv[1]);license_file=pathlib.Path(sys.argv[2])
# Exact full official source and license digests.
sha='0ce521309a14ae84221c823188ff3f821a54ea3f4efd82e63bb373622670f9ec'
assert hashlib.sha256(data.read_bytes()).hexdigest()==sha
assert hashlib.sha256(license_file.read_bytes()).hexdigest()=='ccbb7b96a812b37a88a9cb8dfda92dc251e61c5fca5225ff23f5fc3d33b32a70'
assets=root/'readium-probe/app/src/main/assets/dictionary'
english=sqlite3.connect(assets/'wordnet-3.0.sqlite')
ids=set(x[0] for x in english.execute('SELECT id FROM synset'));english.close()
out=assets/'spanish-wordnet.sqlite'
if out.exists():out.unlink()
db=sqlite3.connect(out)
db.executescript('''
PRAGMA page_size=4096; PRAGMA journal_mode=OFF; PRAGMA synchronous=OFF;
CREATE TABLE lemma(word TEXT NOT NULL,id TEXT NOT NULL,display TEXT NOT NULL, PRIMARY KEY(word,id)) WITHOUT ROWID;
CREATE INDEX lemma_synset ON lemma(id,word);
CREATE TABLE meta(key TEXT PRIMARY KEY,value TEXT NOT NULL) WITHOUT ROWID;
''')
rows=[]
for line in data.read_text(encoding='utf-8').splitlines():
 if not line or line.startswith('#'):continue
 tag,kind,display=line.split('\t',2);offset,pos=tag.split('-');assert kind=='lemma'
 key=('a' if pos=='s' else pos)+offset
 assert key in ids,(key,display)
 word='_'.join(unicodedata.normalize('NFKC',display).lower().split())
 rows.append((word,key,display))
assert len(rows)==57764
db.executemany('INSERT OR IGNORE INTO lemma VALUES(?,?,?)',sorted(rows))
db.executemany('INSERT INTO meta VALUES(?,?)',[('source','MCR 3.0 Spanish via OMW v1.4; CC BY 3.0'),('source_sha256',sha)])
db.commit();print('source rows',len(rows),'unique mapped senses',db.execute('select count(*) from lemma').fetchone()[0]);db.execute('VACUUM');db.close()
(assets/'MCR-LICENSE.txt').write_bytes(license_file.read_bytes())
print(out,out.stat().st_size,hashlib.sha256(out.read_bytes()).hexdigest())
