# Optional: qpdf "Optimize structure"

qpdf (Apache-2.0) can linearize a PDF ("fast web view") and pack objects into compressed object streams, which PdfBox 2 cannot do. LitePDF calls it through a tiny JNI bridge (`app/src/main/cpp/qpdf_jni.cpp`) when the native library `libqpdfjni.so` is present. The default build does not include it, and the app hides the option gracefully.

## Steps

1. Install the Android NDK (r26 or newer) and CMake 3.22+ from Android Studio's SDK Manager.
2. Cross-compile **libjpeg-turbo** and **qpdf** as static libraries for each ABI you ship (`arm64-v8a`, `armeabi-v7a`). For qpdf, configure with:
   ```bash
   cmake -S qpdf -B build-$ABI \
     -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
     -DANDROID_ABI=$ABI -DANDROID_PLATFORM=26 \
     -DBUILD_SHARED_LIBS=OFF -DBUILD_STATIC_LIBS=ON \
     -DREQUIRE_CRYPTO_NATIVE=ON -DUSE_IMPLICIT_CRYPTO=OFF \
     -DLIBJPEG_H_PATH=<jpeg>/include -DLIBJPEG_LIB_PATH=<jpeg>/lib/libjpeg.a \
     -DCMAKE_INSTALL_PREFIX=$PWD/third_party/qpdf/$ABI
   cmake --build build-$ABI --target install
   ```
   Put `libjpeg.a` next to `libqpdf.a` in `third_party/qpdf/$ABI/lib/`.
3. Build the app with the property:
   ```bash
   ./gradlew assemblePdfiumDebug -Plitepdf.qpdf=true
   ```
   CMake links `libqpdfjni.so` against those static libraries (zlib comes from the NDK).
4. In the app, the "Optimize structure (qpdf)" switch becomes available on the compress screen.

If anything fails at runtime, LitePDF keeps the normal compressed file and notes that the optimize step was skipped.
