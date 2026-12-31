#!/bin/sh
# Makes the main page, site/index.html, from the beta page, so that the two always say the same. Run after each change of site/beta.
# The APK is not copied: the main page links to the one in /beta.
set -e
cd "$(dirname "$0")/.."
python3 - <<'P'
def make(src, dst, *pairs):
    s = open(src).read()
    for a, b in pairs:
        assert a in s, (src, a)
        s = s.replace(a, b)
    open(dst, 'w').write(s)
make('site/beta/index.html', 'site/index.html',
    ('<title>Samtaka beta: ', '<title>Samtaka: '), ('content="Beta test page for Samtaka', 'content="Main page for Samtaka'),
    ('href="icon.svg"', 'href="beta/icon.svg"'), ('href="style.css"', 'href="beta/style.css"'), ('href="Samtaka-', 'href="beta/Samtaka-'),
    ('src="samtaka-', 'src="beta/samtaka-'), ('https://liuku.app/beta/', 'https://liuku.app/'))
make('site/beta/privacy.html', 'site/privacy.html',
    ('<title>Samtaka beta privacy', '<title>Samtaka privacy'), ('href="icon.svg"', 'href="beta/icon.svg"'), ('href="style.css"', 'href="beta/style.css"'), ('href="index.html"', 'href="./"'))
P
