#!/usr/bin/env bash
# Pass --lite-only or a verified extra-ai archive, followed by the output directory.
set -euo pipefail
: "${ANDROID_BUILD_TOOLS:?}"
bt="$ANDROID_BUILD_TOOLS"
if [[ "$1" = "--lite-only" ]]; then extra="$1"; else extra=$(realpath "$1"); fi
output=$(realpath "$2")
cd "$(dirname "$0")/.."
version=$(python3 -c 'import xml.etree.ElementTree as E; print(E.parse("app/src/main/AndroidManifest.xml").getroot().get("{http://schemas.android.com/apk/res/android}versionName"))')
base="FlipYear-v$version-arm64"
mkdir -p build/mobile
function make_mobile(){
    tag=$1
    tmp="build/mobile/$tag"
    if [[ "$tag" = Full ]]; then cp "$extra" "$tmp.zip"; else rm -f "$tmp.zip"; fi
    python3 - "$tmp.zip" "$tag" <<'PY'
from zipfile import ZipFile, ZIP_DEFLATED
import sys,os
with ZipFile("build/unsigned.apk") as src, ZipFile(sys.argv[1],"a",compression=ZIP_DEFLATED,compresslevel=5) as dst:
 for item in src.infolist():
    if item.filename.startswith(('lib/armeabi-v7a/','lib/x86_64/')):continue
    # Native libs are extracted on installation (default in this app).
    codec=ZIP_DEFLATED if item.filename.endswith('.so') else item.compress_type
    dst.writestr(item.filename,src.read(item),compress_type=codec)
print('unsigned',sys.argv[2],os.path.getsize(sys.argv[1]),flush=True)
PY
    "$bt/zipalign" -P 16 -f 4 "$tmp.zip" "$tmp.aligned"
    apk="$output/$base-$tag.apk"
    "$bt/apksigner" sign --ks signing/flipyear-debug.jks --ks-pass pass:android --ks-key-alias androiddebugkey --out "$apk" "$tmp.aligned"
    "$bt/apksigner" verify --print-certs "$apk" | grep -Fx 'Signer #1 certificate SHA-256 digest: bc1f2cbc5fbfd8a72b23d7517135eb507f89c45b861ba0da2410b060a75e4ab7'
    "$bt/zipalign" -c -P 16 4 "$apk"
    "$bt/aapt2" dump badging "$apk" | grep -E '^package:|^native-code'
    python3 - "$apk" "$tag" <<'PY'
import sys,hashlib
from zipfile import ZipFile
from pathlib import Path
with ZipFile("build/unsigned.apk") as raw, ZipFile(sys.argv[1]) as packed:
    expected={p for p in raw.namelist() if not p.endswith('/') and not p.startswith(('lib/armeabi-v7a/','lib/x86_64/'))}
    for p in expected: assert packed.read(p)==raw.read(p),p
    extras={p for p in packed.namelist() if p.startswith("assets/extra-ai/")}
    assert len(extras)==(6 if sys.argv[2]=="Full" else 0)
    root=Path("app/src/main/java/com/flipyear/album")
    import runpy
    pins=runpy.run_path("scripts/pack-offline-models.py")["PINS"]
    if extras: assert extras=={"assets/extra-ai/"+p for p in pins}
    for p in extras:
        with packed.open(p) as f:
            h=hashlib.sha256()
            for b in iter(lambda:f.read(1024*1024),b''): h.update(b)
        assert h.hexdigest()==pins[Path(p).name]
        print("verified",p,flush=True)
    assert {p for p in packed.namelist() if not p.endswith('/')}-expected-extras=={'META-INF/ANDROIDD.SF','META-INF/ANDROIDD.RSA','META-INF/MANIFEST.MF'}
print("PASS",sys.argv[2],flush=True)
PY
}
if [[ "$extra" != "--lite-only" ]]; then
    make_mobile Full &
    full=$!
fi
make_mobile Lite
(cd "$output";zip -q -1 "$base-Lite.zip" "$base-Lite.apk";unzip -p "$base-Lite.zip" "$base-Lite.apk"|cmp - "$base-Lite.apk")
echo ZIP_PASS
if [[ -n "${full:-}" ]]; then wait "$full"; fi
