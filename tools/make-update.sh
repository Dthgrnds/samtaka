#!/bin/sh
# After a release build: puts the APK on the beta page, site/beta, and writes site/app/version.json, which the app reads.
# version.json leads to the beta page, never to the APK itself.
# Use: tools/make-update.sh "What is new, in English" 
# Upload the beta page first and version.json last, or the app will tell about a version that is not there.
set -e
cd "$(dirname "$0")/.."
[ -n "$1" ] || { echo "Say what is new."; exit 1; }
sdk=~/Library/Android/sdk/build-tools/35.0.0; apk=app/build/outputs/apk/release/app-release.apk
info=$("$sdk/aapt2" dump badging "$apk" | head -1)
code=$(echo "$info" | sed "s/.*versionCode='\([0-9]*\)'.*/\1/"); v=$(echo "$info" | sed "s/.*versionName='\([^']*\)'.*/\1/")
grep -q "versionCode = $code\$" app/build.gradle.kts || { echo "The APK is not the newest build."; exit 1; }
"$sdk/apksigner" verify --print-certs "$apk" | grep -q "94de1aaf5862ab448536ec4af47f5e77c0f0557585d933d2ccb91835a66bf956" || { echo "Not signed with the right key."; exit 1; }
mkdir -p site/app; rm -f site/beta/Samtaka-*.apk; cp "$apk" "site/beta/Samtaka-$v.apk"
python3 - "$code" "$v" "$1" "$2" > site/app/version.json <<'P'
import json, sys
code, v, en, sv = sys.argv[1:]
print(json.dumps({"versionCode": int(code), "version": v, "url": f"https://samtaka.app/beta/", "news": {k: t for k, t in (("en", en), ("sv", sv)) if t}}, ensure_ascii=False, indent=2))
P
cat site/app/version.json; sha=$(shasum -a 256 "site/beta/Samtaka-$v.apk" | cut -d" " -f1); echo "$sha"
for t in "Samtaka-$v.apk" "$sha"; do grep -q "$t" site/beta/index.html || echo "Update site/beta/index.html: $t is missing."; done
