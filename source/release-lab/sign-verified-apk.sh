#!/usr/bin/env bash
# Run only on the owner's approved persistent signing machine. No private key copying,
# passwords in arguments, automatic key creation, package installation, or network.
set -euo pipefail
umask 077
die(){ printf '%s\n' "$*" >&2; exit 1; }
[ "$#" -eq 9 ] || die "Usage: sign-verified-apk.sh BUILD_TOOLS INPUT EXPECTED_SHA256 PACKAGE VERSION_CODE KEYSTORE ALIAS CERT_SHA256 OUTPUT"
bt=$1; input=$2; sha=$3; pkg=$4; version=$5; key=$6; alias=$7; cert=$8; output=$9
[[ "$sha" =~ ^[a-f0-9]{64}$ && "$cert" =~ ^[a-f0-9]{64}$ ]] || die "Expected hashes must be lowercase SHA-256."
[[ "$pkg" =~ ^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$ && "$version" =~ ^[1-9][0-9]*$ ]] || die "Invalid expected package or version."
[ -f "$input" ] && [ -f "$key" ] && [ ! -L "$key" ] || die "Input or private keystore unavailable."
[ -x "$bt/aapt2" ] && [ -x "$bt/apksigner" ] && [ -x "$bt/zipalign" ] || die "Android build tools unavailable."
[ ! -e "$output" ] && [ ! -L "$output" ] || die "Output already exists."
[ "$(stat -c %u -- "$key")" = "$(id -u)" ] || die "Keystore must be owned by the current signing user."
mode=$(stat -c %a -- "$key"); (( (8#$mode & 077) == 0 )) || die "Keystore is accessible to others."
actual=$(sha256sum -- "$input" | cut -d' ' -f1)
[ "$actual" = "$sha" ] || die "Input artifact hash mismatch."
check_package(){
  local line
  line=$("$bt/aapt2" dump badging "$1" | sed -n '1p')
  [[ "$line" == "package: name='$pkg' versionCode='$version' "* ]] || die "Unexpected APK package or version."
}
check_package "$input"
if "$bt/apksigner" verify "$input" >/dev/null 2>&1; then die "Refusing to re-sign an already signed APK."; fi
parent=$(dirname -- "$output"); [ -d "$parent" ] || die "Output directory missing."
tmp=$(mktemp -d "$parent/.quiet-sign.XXXXXXXX")
trap 'rm -f -- "$tmp/aligned.apk" "$tmp/signed.apk" "$tmp/signed.apk.idsig" "$tmp/verify.txt"; rmdir -- "$tmp" 2>/dev/null || true' EXIT
"$bt/zipalign" -P 16 4 "$input" "$tmp/aligned.apk"
# Deliberately use the normal interactive apksigner password prompt.
"$bt/apksigner" sign --v4-signing-enabled false --ks "$key" --ks-key-alias "$alias" --out "$tmp/signed.apk" "$tmp/aligned.apk"
"$bt/apksigner" verify --print-certs "$tmp/signed.apk" > "$tmp/verify.txt"
found=$(sed -nE 's/^.*certificate SHA-256 digest: ([0-9a-fA-F]{64})$/\1/p' "$tmp/verify.txt" | tr 'A-F' 'a-f' | sort -u)
[ "$found" = "$cert" ] || die "Signing certificate did not match the pinned expected certificate."
check_package "$tmp/signed.apk"
"$bt/zipalign" -c -P 16 4 "$tmp/signed.apk"
# Link into requested name without overwriting, even if another process raced.
ln -- "$tmp/signed.apk" "$output" || die "Could not create unique output."
printf 'Verified package %s version %s; certificate %s\n' "$pkg" "$version" "$cert"
sha256sum -- "$output"
