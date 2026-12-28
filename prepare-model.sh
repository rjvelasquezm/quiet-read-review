#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
target=app/src/main/assets/quiet-kokoro.litertlm
sha=e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1
size=294783298
url=https://huggingface.co/litert-community/Kokoro-82M/resolve/bf1c2405642aa310bd210205c22d3ae1abc253fb/kokoro_int8_fp16.litertlm
verify() { test "$(wc -c < "$1")" -eq "$size" && printf '%s  %s\n' "$sha" "$1" | sha256sum -c -; }
if test -f "$target" && verify "$target"; then exit 0; fi
if test "$#" -eq 1; then verify "$1"; cp -- "$1" "$target.part"
elif test "$#" -eq 0; then curl --fail --location --retry 2 --output "$target.part" "$url"
else echo "Usage: $0 [path-to-verified-model]" >&2; exit 2; fi
verify "$target.part"
mv -- "$target.part" "$target"
