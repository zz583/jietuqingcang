set -e
cd "$(dirname "$0")"; FW=${FW:?robolectric android-all 15 jar}; rm -rf obj out; mkdir -p obj out
javac -nowarn -encoding UTF-8 -source 8 -target 8 -cp $FW -d obj $(find src -name '*.java') 2>&1 | grep -v -E 'JAVA_TOOL|warning' || true
dalvik-exchange --dex --min-sdk-version=26 --output=out/classes.dex obj 2>&1 | grep -v JAVA_TOOL || true
aapt package -f -M AndroidManifest.xml -S res -A assets -I ${FW29:?robolectric android-all 10 jar} -0 arsc -F out/a.apk
(cd out && aapt add a.apk classes.dex >/dev/null)
zipalign -f -p 4 out/a.apk out/b.apk
apksigner sign --ks ${KEY:?path to signing-key.jks} --ks-pass env:KEY_PASS --min-sdk-version 24 --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out out/app.apk out/b.apk 2>&1 | grep -v JAVA_TOOL || true
apksigner verify --min-sdk-version 24 --verbose out/app.apk 2>&1 | grep -E 'Verif|v[23] scheme|ERROR'
zipalign -c -p 4 out/app.apk && echo aligned
aapt dump badging out/app.apk | grep -E 'package|sdk|target|label|permission|launch'
ls -la out/app.apk
