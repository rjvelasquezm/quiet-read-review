#!/usr/bin/env bash
# Test assets only. Official public-domain books, never packaged or uploaded.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p external-fixtures
fetch() {
  local name="$1" url="$2" sha="$3"
  if [ ! -f "external-fixtures/$name" ];then
    curl -fLsS --retry 1 --max-time 90 "$url" -o "external-fixtures/$name.tmp"
    echo "$sha  external-fixtures/$name.tmp" | sha256sum -c -
    mv "external-fixtures/$name.tmp" "external-fixtures/$name"
  fi
  echo "$sha  external-fixtures/$name" | sha256sum -c -
}
fetch DonQuijote3.epub https://www.gutenberg.org/ebooks/2000.epub3.images 9a40acbbc8e640fa0fdc51a057ab3905676d404c4ba44090184098d4d8244fc0
fetch DonQuijote2.epub https://www.gutenberg.org/ebooks/2000.epub.noimages 0609e0b6ca462bfcf7d0c3798f67e542664198c10b403ed3764fb0ba8213c8b9
fetch AliceRackham3.epub https://www.gutenberg.org/ebooks/28885.epub3.images 8fc0e5991b8d9b94d70c06026d804e80852e766554ca162bd4fbba2dc093b605
fetch Darwin6.epub https://www.gutenberg.org/ebooks/2009.epub3.images 734ab06f61101728b42982d6032a440eb79c051f02d4a8456bbe34ea6cb293d0
