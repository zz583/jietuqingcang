# 用法见 README。OVERLAY 可选：指向一个带 assets/ 和 res/ 的文件夹，打包时盖在上面（私有插画用）
set -e
cd "$(dirname "$0")"
OUT="${OUT:-$PWD/out}"; rm -rf "$OUT"; mkdir -p "$OUT/obj"
cp -r assets res "$OUT/"
[ -z "$OVERLAY" ] || cp -r "$OVERLAY/." "$OUT/"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -cp "${FW:?robolectric android-all 15 jar}" -d "$OUT/obj" $(find src -name '*.java')
(cd "$OUT" && dalvik-exchange --dex --min-sdk-version=26 --output=classes.dex obj)
aapt package -f -M AndroidManifest.xml -S "$OUT/res" -A "$OUT/assets" -I "${FW29:?robolectric android-all 10 jar}" -0 arsc -F "$OUT/a.apk"
(cd "$OUT" && aapt add a.apk classes.dex >/dev/null)
zipalign -f -p 4 "$OUT/a.apk" "$OUT/b.apk"
apksigner sign --ks "${KEY:?path to signing-key.jks}" --ks-pass env:KEY_PASS --min-sdk-version 24 --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$OUT/app.apk" "$OUT/b.apk"
apksigner verify --min-sdk-version 24 --print-certs "$OUT/app.apk"
zipalign -c -p 4 "$OUT/app.apk" && echo aligned
