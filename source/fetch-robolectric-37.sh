#!/usr/bin/env bash
# Exact API37 framework simulation used by Robolectric 4.18. Not an emulator.
set -euo pipefail
cd "$(dirname "$0")"
v=17-robolectric-16653203-i7
base="https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented/$v"
dest="toolchain/robo-m2/org/robolectric/android-all-instrumented/$v"
mkdir -p "$dest"
fetch(){
 local ext="$1" digest="$2"
 local name="android-all-instrumented-$v.$ext"
 if [ ! -f "$dest/$name" ];then
  curl -fLsS --retry 1 --max-time 180 "$base/$name" -o "$dest/$name.part"
  echo "$digest  $dest/$name.part"|sha512sum -c -
  mv "$dest/$name.part" "$dest/$name"
 fi
 echo "$digest  $dest/$name"|sha512sum -c -
}
fetch jar 4f3f5dfe017d905949e5c1c1efaf77e9207032d156178a390f8e9f5079a82165b10368fcabd0ffef8b8960a50d1acbd442da10b43fa0564b9cff469308ce4ace
fetch pom a0a92f902613e4ad5826cfb219d3ac83150946b5747af15c8e5d1a1fca27f9b76a53a04d8680033ba6a1f25112bd17d97e8650d688b9b4d075f065f637f9bb79
