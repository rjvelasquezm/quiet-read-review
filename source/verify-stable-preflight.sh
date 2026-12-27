#!/usr/bin/env bash
# Validate an already-built unsigned release. Never installs, signs, builds or ships.
set -euo pipefail
cd "$(dirname "$0")"
version="${1:?pass integer versionCode}"
[[ "$version" =~ ^[0-9]+$ ]]
export JAVA_HOME="$PWD/toolchain/jdk"
sdk="$PWD/toolchain/sdk/build-tools/37.0.0"
apk="${2:-$PWD/readium-probe/app/build/outputs/apk/release/app-release-unsigned.apk}"
test -f "$apk"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
"$sdk/aapt2" dump badging "$apk" > "$tmp/badging"
grep -E '^package:|^sdkVersion:|^targetSdkVersion:|^application-label:|^native-code:|^uses-permission:' "$tmp/badging"
grep -q "name='com.quietpixel.reader' versionCode='$version'" "$tmp/badging"
grep -q "compileSdkVersion='37'" "$tmp/badging"
grep -q "targetSdkVersion:'37'" "$tmp/badging"
grep -q "native-code: 'arm64-v8a'" "$tmp/badging"
if grep -E 'android.permission.(INTERNET|ACCESS_NETWORK_STATE)|application-debuggable' "$tmp/badging";then exit 2;fi
"$sdk/zipalign" -c -P 16 4 "$apk"
echo "16 KiB native alignment PASS"
if "$sdk/apksigner" verify "$apk" > "$tmp/signature" 2>&1;then echo "Unexpected signature";exit 3;fi
cat "$tmp/signature"
grep -q 'Missing META-INF/MANIFEST.MF' "$tmp/signature"
python3 - "$apk" <<'PY'
import sys,zipfile,hashlib,pathlib
p=pathlib.Path(sys.argv[1])
expected={
'wordnet-3.0.sqlite':'18607081e7391d8c7f068492a4c0f83544612aa471fc8083eb072a9ad57e39e3',
'WordNet-LICENSE.txt':'7731175a77952e259390b496fab905e57118b8d19ad3a8383c67eee724ff443f',
'spanish-wordnet.sqlite':'8e7ef53df966eb3ca79b4d39a698aa2e5d0be2a464a3369202d1b5cbfd240a0c',
'MCR-LICENSE.txt':'ccbb7b96a812b37a88a9cb8dfda92dc251e61c5fca5225ff23f5fc3d33b32a70',
'MCR-ATTRIBUTION.txt':'7c1a25e8ee658833d0b015f9604e4db912aa8310a474d3d3a442bebb8b17d666'
}
with zipfile.ZipFile(p) as z:
 assert z.testzip() is None
 for name,digest in expected.items():
  n='assets/dictionary/'+name;b=z.read(n);actual=hashlib.sha256(b).hexdigest();print(n,len(b),actual)
  assert actual==digest and b==pathlib.Path('readium-probe/app/src/main/'+n).read_bytes()
 prefix='assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/'
 actual_model={k:hashlib.sha256(z.read(prefix+k)).hexdigest() for k in ['duration_predictor.int8.onnx','text_encoder.int8.onnx','vector_estimator.int8.onnx','vocoder.int8.onnx','tts.json','unicode_indexer.bin','voice.bin']}
 host_test={l.split()[2]:l.split()[1] for l in pathlib.Path('HOST-VOICE-MATRIX-0.48-VERIFICATION.txt').read_text().splitlines() if l.startswith('SHA256 ')}
 assert actual_model==host_test
 for k,digest in sorted(actual_model.items()): print(prefix+k,digest)
 assert [x for x in z.namelist() if x.lower().endswith('.epub')]==['assets/fidelity.epub']
 assert sorted(set(x.split('/')[1] for x in z.namelist() if x.startswith('lib/') and x.endswith('.so')))==['arm64-v8a']
 print('Only synthetic EPUB asset, ARM64 native libraries.')
print('ZIP integrity PASS',p.stat().st_size,hashlib.sha256(p.read_bytes()).hexdigest())
PY
