#!/usr/bin/env python3
"""Run on the build computer before handing an unsigned, side-by-side pair to a signer."""
from pathlib import Path
import re, subprocess, sys, hashlib, zipfile
bt,reader,bridge=map(Path,sys.argv[1:])
def run(*argv):
    return subprocess.check_output([str(x) for x in argv],text=True,stderr=subprocess.STDOUT)
def dump(apk,what,*more):
    return run(bt/"aapt2","dump",what,apk,*more)
def unsigned(apk):
    assert zipfile.is_zipfile(apk) and zipfile.ZipFile(apk).testzip() is None
    result=subprocess.run([str(bt/"apksigner"),"verify",str(apk)],capture_output=True)
    assert result.returncode != 0, "Unexpected signing identity; do not deliver"
def pkg(apk,name,version):
    line=dump(apk,"badging").splitlines()[0]
    assert line.startswith(f"package: name='{name}' versionCode='{version}' "),line
    unsigned(apk)
def xml(apk):
    return dump(apk,"xmltree","--file","AndroidManifest.xml")
def permissions(apk):
    return dump(apk,"permissions")
r="com.quietpixel.reader"; b="com.quietpixel.reader.ai"; p=b+".BIND_PRIVATE"
pkg(reader,r,12);pkg(bridge,b,1)
rx=xml(reader);bx=xml(bridge)
rp=permissions(reader);bp=permissions(bridge)
assert f"uses-permission: name='{p}'" in rp and "com.quietpixel.planbridge.BIND_PRIVATE" not in rp
assert "android.permission.INTERNET" not in rp and "MlKitInitProvider" not in rx
assert f'"{b}"' in rx and '"com.quietpixel.planbridge"' not in rx
assert "permission: "+p in bp and "com.quietpixel.planbridge.BIND_PRIVATE" not in bp
assert "android.permission.INTERNET" in bp
assert f'"{r}"' in bx and '"com.quietpixel.readiumlab"' not in bx
assert '"com.quietpixel.planbridge.PlanBridgeService"' in bx
# Confirm the exported service is guarded by the exact stable signature permission.
assert re.search(r'protectionLevel[^\n]*=(?:0x0*2|signature)(?:\s|$)',bx), "Permission not signature-only"
assert re.search(r'android:permission[^\n]*"'+re.escape(p)+'"',bx), "Service permission missing"
assert '"com.quietpixel.readiumlab.MainActivity"' in rx
for apk in [reader,bridge]:
    print(f"{hashlib.sha256(apk.read_bytes()).hexdigest()}  {apk.name}")
print("Stable pair: distinct package identity and private permission; reader offline; both unsigned.")
