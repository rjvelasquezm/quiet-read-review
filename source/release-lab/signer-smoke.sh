#!/usr/bin/env bash
# Requires JAVA_HOME and paths to Android build-tools and platform android.jar. Disposable local key.
set -euo pipefail
umask 077
BT=$1; PLATFORM=$2; S=$(cd "$(dirname "$0")" && pwd)/sign-verified-apk.sh
D=$(mktemp -d)
trap 'rm -rf -- "$D"' EXIT
cat > "$D/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.quietpixel.signersynthetic" android:versionCode="42" android:versionName="synthetic">
<uses-sdk android:minSdkVersion="33" android:targetSdkVersion="37"/><application android:label="Signing test only"/>
</manifest>
XML
"$BT/aapt2" link -I "$PLATFORM" --manifest "$D/AndroidManifest.xml" -o "$D/unsigned.apk"
python -c 'import secrets;print(secrets.token_urlsafe(32))' > "$D/pass"
"$JAVA_HOME/bin/keytool" -genkeypair -alias synthetic -keyalg RSA -keysize 2048 -validity 2 -dname "CN=Disposable synthetic signing test" -keystore "$D/lab.p12" -storetype PKCS12 -storepass:file "$D/pass" >/dev/null 2>&1
chmod 600 "$D/lab.p12"
CERT=$("$JAVA_HOME/bin/keytool" -exportcert -alias synthetic -keystore "$D/lab.p12" -storepass:file "$D/pass" | sha256sum | cut -d' ' -f1)
SHA=$(sha256sum "$D/unsigned.apk"|cut -d' ' -f1); BAD=$(printf '0%.0s' {1..64})
"$S" "$BT" "$D/unsigned.apk" "$SHA" com.quietpixel.signersynthetic 42 "$D/lab.p12" synthetic "$CERT" "$D/signed.apk" < "$D/pass" > "$D/positive.log" 2>&1
test -s "$D/signed.apk"; "$BT/apksigner" verify "$D/signed.apk"
reject(){ local label=$1;shift; if "$@" < "$D/pass" > "$D/neg.log" 2>&1; then echo "Unexpected success: $label";exit 1; fi; printf '%s: %s\n' "$label" "$(tail -1 "$D/neg.log")"; }
reject hash "$S" "$BT" "$D/unsigned.apk" "$BAD" com.quietpixel.signersynthetic 42 "$D/lab.p12" synthetic "$CERT" "$D/rejected.apk"
reject package "$S" "$BT" "$D/unsigned.apk" "$SHA" com.quietpixel.wrong 42 "$D/lab.p12" synthetic "$CERT" "$D/rejected.apk"
reject version "$S" "$BT" "$D/unsigned.apk" "$SHA" com.quietpixel.signersynthetic 43 "$D/lab.p12" synthetic "$CERT" "$D/rejected.apk"
reject certificate "$S" "$BT" "$D/unsigned.apk" "$SHA" com.quietpixel.signersynthetic 42 "$D/lab.p12" synthetic "$BAD" "$D/rejected.apk"
SIGNED_SHA=$(sha256sum "$D/signed.apk"|cut -d' ' -f1)
reject already_signed "$S" "$BT" "$D/signed.apk" "$SIGNED_SHA" com.quietpixel.signersynthetic 42 "$D/lab.p12" synthetic "$CERT" "$D/rejected.apk"
reject no_overwrite "$S" "$BT" "$D/unsigned.apk" "$SHA" com.quietpixel.signersynthetic 42 "$D/lab.p12" synthetic "$CERT" "$D/signed.apk"
chmod 644 "$D/lab.p12"
reject permissive_key "$S" "$BT" "$D/unsigned.apk" "$SHA" com.quietpixel.signersynthetic 42 "$D/lab.p12" synthetic "$CERT" "$D/rejected.apk"
test ! -e "$D/rejected.apk"; test "$SIGNED_SHA" = "$(sha256sum "$D/signed.apk"|cut -d' ' -f1)"
test -z "$(find "$D" -maxdepth 1 -type d -name '.quiet-sign.*' -print)"
printf 'Verified 1 positive and 7 negative signing cases; no temporary signing artifacts remain. Disposable test identity removed on exit.\n'
