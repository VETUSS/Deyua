#!/usr/bin/env bash
# pack.sh <version-label> [repack.py extra args...]
#   repack -> zipalign -p 4 -> apksigner (v1/v2/v3) -> verify + .so alignment check
#   out: D:/xm/out/Deyva-<label>.apk
set -euo pipefail
source /d/xm/work/setenv.sh
LABEL="${1:?usage: pack.sh <version-label> [extra repack args]}"
shift || true
OUT="D:/xm/out/Deyva-${LABEL}.apk"
UNSIGNED="D:/xm/out/unsigned-${LABEL}.apk"
ALIGNED="D:/xm/out/aligned-${LABEL}.apk"

python /d/xm/work/repack.py --out "$UNSIGNED" "$@"
zipalign -p -f 4 "$UNSIGNED" "$ALIGNED"
apksigner.bat sign --ks /d/xm/work/debug.keystore --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" "$ALIGNED"
apksigner.bat verify --print-certs "$OUT" | head -4
python - "$OUT" <<'PY'
import sys, zipfile, struct
p = sys.argv[1]; bad = 0
z = zipfile.ZipFile(p); f = open(p, 'rb')
for i in z.infolist():
    if not i.filename.endswith('.so'):
        continue
    f.seek(i.header_offset); h = f.read(30)
    nlen, elen = struct.unpack('<HH', h[26:30])
    off = i.header_offset + 30 + nlen + elen
    ok = (i.compress_type == 0 and off % 4096 == 0)
    bad += 0 if ok else 1
    print('  %-42s method=%d off=%d mod4096=%d %s' %
          (i.filename, i.compress_type, off, off % 4096, 'OK' if ok else 'BAD'))
print('BAD entries:', bad)
sys.exit(1 if bad else 0)
PY
ls -la "$OUT"
