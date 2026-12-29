# 用法见 README。先运行一次 fetch-ocr.sh。
# OVERLAY 可选：指向一个带 assets/ 和 res/ 的文件夹，打包时盖在上面（私有插画用）
# LITE=1：不带认字模型的小体积版，没有 AI 检查，其余一样
set -e
cd "$(dirname "$0")"
[ -f ocr/classes.jar ] || { echo "先运行 android/fetch-ocr.sh"; exit 1; }
OUT="${OUT:-$PWD/out}"; rm -rf "$OUT"; mkdir -p "$OUT/obj" "$OUT/pack/lib"
cp -r assets res "$OUT/"
[ -n "$LITE" ] || { mkdir "$OUT/assets/ocr"; cp ocr/assets/*.onnx "$OUT/assets/ocr/"; }
[ -z "$OVERLAY" ] || cp -r "$OVERLAY/." "$OUT/"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -cp "${FW:?robolectric android-all 15 jar}:ocr/classes.jar" -d "$OUT/obj" $(find src -name '*.java')
ORT="$PWD/ocr/classes.jar"
(cd "$OUT" && dalvik-exchange --dex --min-sdk-version=26 --output=pack/classes.dex obj "$ORT")
[ -n "$LITE" ] || cp -r ocr/jni/arm64-v8a ocr/jni/armeabi-v7a "$OUT/pack/lib/"
aapt package -f -M AndroidManifest.xml -S "$OUT/res" -A "$OUT/assets" -I "${FW29:?robolectric android-all 10 jar}" -0 arsc -F "$OUT/a.apk"
(cd "$OUT/pack" && aapt add ../a.apk $(find classes.dex lib -type f) >/dev/null)
zipalign -f -p 4 "$OUT/a.apk" "$OUT/b.apk"
apksigner sign --ks "${KEY:?path to signing-key.jks}" --ks-pass env:KEY_PASS --min-sdk-version 24 --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$OUT/app.apk" "$OUT/b.apk"
apksigner verify --min-sdk-version 24 --print-certs "$OUT/app.apk"
zipalign -c -p 4 "$OUT/app.apk" && echo aligned
