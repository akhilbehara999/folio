#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
platform="${ANDROID_JAR:-${ANDROID_HOME:?Set ANDROID_HOME}/platforms/android-35/android.jar}"
tools="${ANDROID_BUILD_TOOLS:-${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0}"
java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}"
out="${BUILD_DIR:-$PWD/build}"
mkdir -p "$out"/{classes,dex,assets}
zxing="${ZXING_JAR:-$out/zxing.jar}"
if [[ ! -f "$zxing" ]]; then
    curl -fL --retry 2 'https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar' -o "$zxing"
fi
echo "8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82  $zxing" | sha256sum -c -
python3 scripts/sample.py "$out/assets/night-drive.wav"
cp docs/THIRD_PARTY_NOTICES.txt "$out/assets/"
"$tools/aapt2" compile --dir app/src/main/res -o "$out/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest app/src/main/AndroidManifest.xml -A "$out/assets" -o "$out/raw.apk" "$out/resources.zip"
find app/src/main/java -name '*.java' > "$out/sources"
"${java_bin}javac" --release 11 -cp "$platform:$zxing" -d "$out/classes" @"$out/sources"
"${java_bin}jar" cf "$out/app.jar" -C "$out/classes" .
"$tools/d8" --min-api 24 --lib "$platform" --output "$out/dex" "$out/app.jar" "$zxing"
(cd "$out/dex" && zip -q -j "$out/raw.apk" classes*.dex)
"$tools/zipalign" -f -P 16 4 "$out/raw.apk" "$out/aligned.apk"
key="${SIGNING_KEYSTORE:-$out/local-signing.p12}"
alias="${SIGNING_ALIAS:-sound-circle}"
password="${SIGNING_PASSWORD_FILE:-$out/local-signing-pass}"
if [[ ! -f "$key" ]]; then
    if [[ -n "${SIGNING_KEYSTORE:-}" ]]; then echo "Signing key not found" >&2; exit 1; fi
    umask 077
    [[ -f "$password" ]] || python3 -c 'import secrets; print(secrets.token_hex(24))' > "$password"
    "${java_bin}keytool" -genkeypair -alias "$alias" -keystore "$key" -storepass:file "$password" \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Sound Circle Android"
fi
"$tools/apksigner" sign --ks "$key" --ks-pass "file:$password" --ks-key-alias "$alias" \
    --out "$out/Sound-Circle-1.1.0.apk" "$out/aligned.apk"
"$tools/apksigner" verify "$out/Sound-Circle-1.1.0.apk"
echo "$out/Sound-Circle-1.1.0.apk"
