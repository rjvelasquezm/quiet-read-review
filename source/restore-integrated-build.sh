#!/usr/bin/env bash
# Recreate verified public dependencies for the isolated lab. Source archive excludes all keys,
# model weights, compiled artifacts, caches, and local paths. Never connects to a phone.
set -euo pipefail
cd "$(dirname "$0")"
root="$PWD"
mkdir -p toolchain/dl
cd toolchain
get() { local url="$1" path="$2"; [ -f "$path" ] || curl -fLsS --retry 1 --max-time 240 "$url" -o "$path.tmp" && { [ -f "$path" ] || mv "$path.tmp" "$path"; }; }
get https://services.gradle.org/distributions/gradle-9.7.0-bin.zip dl/gradle.zip &
get https://dl.google.com/android/repository/build-tools_r37_linux.zip dl/build-tools.zip &
get https://dl.google.com/android/repository/platform-37.0_r02.zip dl/platform.zip &
get https://dl.google.com/android/repository/platform-tools_r37.0.4-linux.zip dl/platform-tools.zip &
get 'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz' dl/jdk.tar.gz &
get https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar dl/sherpa.aar &
get https://huggingface.co/csukuangfj2/sherpa-onnx-apk/resolve/main/tts-engine-new/2.0.4/sherpa-onnx-2.0.4-arm64-v8a-eng-tts-engine-sherpa-onnx-supertonic-3-tts-int8-2026-05-11.apk dl/publisher.apk &
get https://dl.google.com/android/repository/repository2-3.xml dl/repository.xml &
wait
sha256sum -c <<'SUMS'
84fbba45c7f4c64abc77460e1c00f541e9f960e3c7ed2538f1ede19eacd873ae  dl/gradle.zip
bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e  dl/jdk.tar.gz
1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc  dl/sherpa.aar
3e562106454b01ee0b00af0a6d9ea2509704ca0eb873415108c17d6a7d6d7f74  dl/publisher.apk
SUMS
sha1sum -c <<'SUMS'
70954e99f4c3d9d46ee70fa32624672fe7cd6ebe  dl/build-tools.zip
ed8ebf7f8822a4de5686d427f237d2fa30ff7410  dl/platform.zip
ea47cb02c83c6194957d618fe62c3d68bccd7f38  dl/platform-tools.zip
SUMS
[ -d gradle-9.7.0 ] || unzip -q dl/gradle.zip
if [ ! -x jdk/bin/java ]; then mkdir -p jdk; tar -xzf dl/jdk.tar.gz --strip-components=1 -C jdk; fi
mkdir -p sdk/platforms sdk/build-tools
[ -f sdk/platforms/android-37.0/android.jar ] || unzip -q dl/platform.zip -d sdk/platforms
if [ ! -x sdk/build-tools/37.0.0/aapt2 ]; then unzip -q dl/build-tools.zip -d sdk/build-tools; mv sdk/build-tools/android-37.0 sdk/build-tools/37.0.0; fi
[ -x sdk/platform-tools/adb ] || unzip -q dl/platform-tools.zip -d sdk
python3 - <<'PY'
from lxml import etree as E
from copy import deepcopy
d=E.parse('dl/repository.xml')
root=d.getroot()
maps={'platforms;android-37.0':('platforms/android-37.0','ed8ebf7f8822a4de5686d427f237d2fa30ff7410'),
      'build-tools;37.0.0':('build-tools/37.0.0','70954e99f4c3d9d46ee70fa32624672fe7cd6ebe'),
      'platform-tools':('platform-tools','ea47cb02c83c6194957d618fe62c3d68bccd7f38')}
for key,(path,digest) in maps.items():
 nodes=d.xpath('//*[local-name()="remotePackage" and @path=$key]',key=key)
 node=next(n for n in nodes if digest in n.xpath('.//*[local-name()="checksum"]/text()'))
 out=E.Element(root.tag,nsmap=root.nsmap)
 for lic in root.xpath('./*[local-name()="license"]'):
  if lic.attrib['id'] in node.xpath('./*[local-name()="uses-license"]/@ref'):out.append(deepcopy(lic))
 p=E.Element('localPackage',path=key)
 for field in node:
  if E.QName(field).localname in ('type-details','revision','display-name','uses-license','dependencies'):p.append(deepcopy(field))
 out.append(p)
 E.ElementTree(out).write('sdk/'+path+'/package.xml',xml_declaration=True,encoding='UTF-8')
PY
cd "$root/readium-probe"
printf 'sdk.dir=%s\n' "$root/toolchain/sdk" > local.properties
mkdir -p libs
cp "$root/toolchain/dl/sherpa.aar" libs/
python3 - <<'PY'
import zipfile,pathlib
z=zipfile.ZipFile('../toolchain/dl/publisher.apk')
for i in z.namelist():
 if i.startswith('assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/') and not i.endswith('/'):
  p=pathlib.Path('app/src/main')/i;p.parent.mkdir(parents=True,exist_ok=True)
  if not p.exists():p.write_bytes(z.read(i))
PY
proxy=${HTTPS_PROXY:-${https_proxy:-}}
export JAVA_HOME="$root/toolchain/jdk" GRADLE_USER_HOME="$root/toolchain/gradle-home" ANDROID_USER_HOME="$root/toolchain/android-home"
mkdir -p "$GRADLE_USER_HOME" "$ANDROID_USER_HOME"
export GRADLE_OPTS="-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts"
if [ -n "$proxy" ]; then
 read -r host port < <(python3 -c 'from urllib.parse import urlsplit;import sys;p=urlsplit(sys.argv[1]);print(p.hostname,p.port)' "$proxy")
 export GRADLE_OPTS="$GRADLE_OPTS -Dhttps.proxyHost=$host -Dhttps.proxyPort=$port -Dhttp.proxyHost=$host -Dhttp.proxyPort=$port"
fi
if [ "${1:-}" = "--deps-only" ]; then
  echo "Verified toolchain and bundled dependencies restored; no unchanged APK assembled."
  exit 0
fi
"$root/toolchain/gradle-9.7.0/bin/gradle" --no-daemon :app:assembleDebug
