#!/usr/bin/env bash
# pack.sh <version-label> [--release] [repack.py extra args...]
#   repack -> zipalign -p 4 -> apksigner (v1/v2/v3) -> verify + .so alignment check
#   out: D:/xm/out/Deyva-<label>.apk
#
# --release  用私有正式密钥 work/deyva-release.keystore 签名，并核对证书指纹与
#            About.kt 里 BuildIntegrity.OFFICIAL_CERT_SHA256 一致。
#            不传则沿用 AOSP debug 密钥（密码 "android" 是公开的，任何人都能签出
#            同指纹的包，只可用于自测，绝不能对外分发）。
set -euo pipefail
source /d/xm/work/setenv.sh
LABEL="${1:?usage: pack.sh <version-label> [--release] [extra repack args]}"
shift || true

RELEASE=0
ARGS=()
for a in "$@"; do
  if [ "$a" = "--release" ]; then RELEASE=1; else ARGS+=("$a"); fi
done

OUT="D:/xm/out/Deyva-${LABEL}.apk"
UNSIGNED="D:/xm/out/unsigned-${LABEL}.apk"
ALIGNED="D:/xm/out/aligned-${LABEL}.apk"

if [ "$RELEASE" = "1" ]; then
  KS="/d/xm/work/deyva-release.keystore"
  PASSFILE="/d/xm/work/.deyva-release.pass"
  [ -f "$KS" ] || { echo "!! 缺少正式密钥 $KS"; exit 1; }
  [ -f "$PASSFILE" ] || { echo "!! 缺少密钥密码文件 $PASSFILE"; exit 1; }
  KS_PASS="$(cat "$PASSFILE")"
  echo "[pack] 正式签名模式（RSA-4096 私有密钥）"
else
  KS="/d/xm/work/debug.keystore"
  KS_PASS="android"
  echo "[pack] 调试签名模式 —— 此包不可对外分发（debug 密钥是公开的）"
fi

if [ ${#ARGS[@]} -gt 0 ]; then
  python /d/xm/work/repack.py --out "$UNSIGNED" "${ARGS[@]}"
else
  python /d/xm/work/repack.py --out "$UNSIGNED"
fi
zipalign -p -f 4 "$UNSIGNED" "$ALIGNED"
apksigner.bat sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" "$ALIGNED"
apksigner.bat verify --print-certs "$OUT" | head -4

ACTUAL="$(apksigner.bat verify --print-certs "$OUT" \
  | grep -i 'SHA-256 digest' | head -1 | sed 's/.*: *//' | tr -d ':\r' | tr 'A-F' 'a-f')"

if [ "$RELEASE" = "1" ]; then
  ABOUT="/d/xm/deyva_src/android/app/src/main/java/com/spektra/android/About.kt"
  EXPECTED="$(grep -o 'OFFICIAL_CERT_SHA256 = "[0-9a-f]*"' "$ABOUT" | sed 's/.*"\([0-9a-f]*\)"/\1/')"
  echo "[pack] 证书指纹 期望=$EXPECTED"
  echo "[pack] 证书指纹 实际=$ACTUAL"
  if [ -z "$EXPECTED" ]; then
    echo "!! About.kt 里没找到 OFFICIAL_CERT_SHA256 —— 装到真机上会一律显示「非官方构建」"
    exit 1
  fi
  if [ "$EXPECTED" != "$ACTUAL" ]; then
    echo "!! 指纹不一致：这个包装上后会被判成「非官方构建」。改 About.kt 或换回对应密钥。"
    exit 1
  fi
  echo "[pack] 指纹一致，装到真机应显示「官方构建」"
else
  echo "[pack] 注意：此包指纹与 About.kt 内置的官方指纹不同，装机后显示「开发构建」或「非官方构建」"
fi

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
