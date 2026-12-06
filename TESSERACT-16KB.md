# Reconstrucao das .so 32 bits do Tesseract4Android 4.9.0 (16 KB) — Lago Scanner 1.33

Fonte: https://github.com/adaptech-cz/tesseract4android — tag 4.9.0
(Tesseract 5.5.1, Leptonica 1.85.0, libjpeg v9f, libpng 1.6.48)

Motivo: o AAR 4.9.0 original traz as .so de 64 bits com p_align 0x4000, mas as
de 32 bits (armeabi-v7a, x86) com p_align 0x1000. Causa raiz: o NDK r27 so
aplica `-Wl,-z,max-page-size=16384` via ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON
para ABIs de 64 bits (ver android.toolchain.cmake/flags.cmake); as de 32 bits
ficam em 4 KB mesmo com a flag do upstream.

Comando usado (por ABI: armeabi-v7a e x86), NDK 27.2.12479018, platform android-21:
  cmake -S <src>/tesseract4android/src/main/cpp -B build-<ABI> -G "Unix Makefiles" \
    -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
    -DANDROID_ABI=<ABI> -DANDROID_PLATFORM=android-21 -DCMAKE_BUILD_TYPE=Release \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_MODULE_PATH=/home/hatch/workspace/tess-build/cmake-modules \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
    -DCMAKE_MODULE_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
    -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
  cmake --build build-<ABI> -j4
  llvm-strip das 8 .so resultantes

O shim cmake-modules/AndroidNdkModules.cmake (reposto no arquivo
`dependencies/tesseract-rebuild/AndroidNdkModules.cmake` desta cópia)
repõe o módulo removido no NDK r27, necessário para o cpufeatures do
armeabi-v7a (NEON). Use `-DCMAKE_MODULE_PATH=<esta cópia>/dependencies/tesseract-rebuild` no comando acima.

AAR final: tesseract4android-4.9.0.aar neste diretorio (copia do que foi
instalado em lago133-build/LagoScanner/dependencies/), SHA-256
c807cee020a54fa0c5c40f106105911b683e168c079048e4d6216621c8d6b97f.
Original preservado em /tmp/tesseract4android-4.9.0.aar.orig.

Compatibilidade verificada: NEEDED identico ao original; nenhum simbolo
indefinido novo; JNI: 47/47 em libtesseract.so e 66/66 em libleptonica.so
(por ABI). Diferenca residual: ~13-20 simbolos C++ internos exportados
(template instantiations) presentes no original e ausentes no rebuild —
nenhum e' JNI nem referenciado pelo app.

ATENCAO: re-rodar dependencies/fetch.sh baixa o AAR original do JitPack e
sobrescreve este AAR customizado (e o sha256sum -c falharia). Nao re-rodar
sem reaplicar este rebuild.
