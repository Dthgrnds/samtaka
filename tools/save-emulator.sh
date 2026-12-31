#!/bin/sh
# Saves web/index.html as one fixed file with the app's version. A saved version is never changed.
set -e
cd "$(dirname "$0")/.."
v=${1:-$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)}
out="emulators/samtaka-$v.html"
[ ! -e "$out" ] || { echo "$out exists. Raise versionName first."; exit 1; }
awk -v v="$v" '/<script src="clock.js"><\/script>/ { print "<script>"; while ((getline line < "web/clock.js") > 0) print line; print "</script>"; next } { gsub(/@VERSION@/, v); gsub(/Samtaka emulator/, "Samtaka " v " emulator"); print }' web/index.html > "$out"
echo "$out"
