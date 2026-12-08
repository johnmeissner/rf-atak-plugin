#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Compile check of the ATAK plugin's Java without the ATAK SDK (atak/compile-check/README.md).
# Usage: scripts/atak-compile-check.sh [android.jar]   (default: the newest platform under $ANDROID_HOME)
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
aj=${1:-$(ls -d "${ANDROID_HOME:?set ANDROID_HOME or pass android.jar}"/platforms/android-* | sort -V | tail -1)/android.jar}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
javac -nowarn -d "$work/stubs" -cp "$aj" $(find "$root/atak/compile-check/stubs" -name '*.java')
python3 - "$root" "$work/gen" <<'PY'
import glob, os, re, sys
root, out = sys.argv[1], sys.argv[2]
res = {k: set() for k in ('id', 'layout', 'string', 'array', 'drawable', 'style')}
main = os.path.join(root, 'atak/app/src/main')
for f in glob.glob(main + '/res/layout/*.xml'):
    res['id'] |= set(re.findall(r'@\+id/(\w+)', open(f).read()))
for f in glob.glob(main + '/java/**/*.java', recursive=True):
    for k, v in re.findall(r'R\.(\w+)\.(\w+)', open(f).read()):
        res[k].add(v)
n = 0x7f000000
src = 'package me.radiomesh.rfdl.atak;\npublic final class R {\n'
for k, names in res.items():
    src += '  public static final class %s {\n' % k
    for v in sorted(names):
        n += 1
        src += '    public static final int %s = %d;\n' % (v, n)
    src += '  }\n'
os.makedirs(out + '/me/radiomesh/rfdl/atak', exist_ok=True)
open(out + '/me/radiomesh/rfdl/atak/R.java', 'w').write(src + '}\n')
PY
# Every R.<kind>.<name> the code uses must exist in res/.
for s in $(grep -rhoE 'R\.string\.\w+' "$root/atak/app/src/main/java" | sort -u | sed 's/R.string.//'); do
  grep -q "name=\"$s\"" "$root/atak/app/src/main/res/values/strings.xml" || { echo "missing string $s"; exit 1; }
done
for s in $(grep -rhoE 'R\.array\.\w+' "$root/atak/app/src/main/java" | sort -u | sed 's/R.array.//'); do
  grep -q "name=\"$s\"" "$root/atak/app/src/main/res/values/arrays.xml" || { echo "missing array $s"; exit 1; }
done
for api in iplugin legacy; do   # both plugin entry points (ATAK 5.x and 4.x)
  javac -source 17 -target 17 -nowarn -d "$work/classes-$api" -cp "$aj:$work/stubs" \
    $(find "$root/atak/app/src/main/java" "$root/atak/app/src/$api/java" "$root/core-java/src/main/java" -name '*.java') \
    "$work/gen/me/radiomesh/rfdl/atak/R.java"
  echo "ATAK plugin Java ($api entry point) compiles against $(basename "$(dirname "$aj")") and the stand-ins"
done
