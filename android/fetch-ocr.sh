# 下载认字用的引擎和模型到 android/ocr（约 45 MB，不进仓库）
#   引擎 ONNX Runtime 1.20.0：MIT 许可；模型 PP-OCRv4（来自 rapidocr-onnxruntime 1.4.4）：Apache-2.0 许可
set -e
cd "$(dirname "$0")"; rm -rf ocr; mkdir -p ocr/tmp; cd ocr/tmp
curl -sSf -o ort.aar https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.20.0/onnxruntime-android-1.20.0.aar
pip download -q --no-deps --ignore-requires-python -d . rapidocr-onnxruntime==1.4.4
unzip -q ort.aar classes.jar 'jni/arm*' -d ..
unzip -qj ./*.whl '*_det_infer.onnx' '*_rec_infer.onnx'
mkdir ../assets; mv ./*_det_infer.onnx ../assets/det.onnx; mv ./*_rec_infer.onnx ../assets/rec.onnx
cd ..; rm -rf tmp
sha256sum -c <<'SUM'
69f3821a90d07c9d2c4f5bc7640cdb0ff5df28962a5bd87fd95f3410bbfc421c  classes.jar
52329b7c8e5fcd5c1aa88b01093215faaef362e3f3d0e374cb8b10d1e4704677  jni/arm64-v8a/libonnxruntime.so
ac94a0df9d6f2e4eb2a18723807e4cb2e38b5a78bceb9c367bcbf84633171649  jni/arm64-v8a/libonnxruntime4j_jni.so
634fc9868e3ac188f78feb75c9fd8bfe6cb5f52bda84df0863fbaebe083e6350  jni/armeabi-v7a/libonnxruntime.so
bd95ce75c1e0ec91b563c9953b52b595a2edfc5fb4ca6e5f0ca30f0935824838  jni/armeabi-v7a/libonnxruntime4j_jni.so
d2a7720d45a54257208b1e13e36a8479894cb74155a5efe29462512d42f49da9  assets/det.onnx
48fc40f24f6d2a207a2b1091d3437eb3cc3eb6b676dc3ef9c37384005483683b  assets/rec.onnx
SUM
