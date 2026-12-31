#!/bin/sh
# Copies the newest test screenshots into docs/images, for the README. Run the screen tests first.
set -e
cd "$(dirname "$0")/.."
for n in slate-landscape slate-portrait clap-flash home; do sips -Z 1100 "app/build/screens/$n.png" --out "docs/images/$n.png" >/dev/null; done
