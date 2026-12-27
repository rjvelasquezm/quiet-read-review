#!/usr/bin/env bash
# Official test-publications only, kept locally outside source/APK.
set -euo pipefail
cd "$(dirname "$0")"
./fetch-public-corpus.sh
fetch(){
  local name="$1" url="$2" sha="$3"
  local file="external-fixtures/$name"
  if [ ! -f "$file" ];then
    curl -fLsS --retry 1 --max-time 90 "$url" -o "$file.tmp"
    echo "$sha  $file.tmp"|sha256sum -c -
    mv "$file.tmp" "$file"
  fi
  echo "$sha  $file"|sha256sum -c -
}
fetch Reminiscences.epub https://www.gutenberg.org/ebooks/60979.epub3.images 9ac54344941f287af4dcbe2c6eb5e3610a4c34239bff2dedb2fc025314506f3b
fetch Ifigenia.epub https://banescoprod-2026.s3.amazonaws.com/wp-content/uploads/2025/07/ifigenia.epub 4941a76970c09f0e357167547038f73d8e1dc988168922e14a03655dae062a3c
