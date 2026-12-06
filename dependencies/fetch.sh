#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
base=https://repo.maven.apache.org/maven2
for package in bcprov bcpkix bcutil; do
    name="$package-jdk15to18"
    curl -fsSL "$base/org/bouncycastle/$name/1.87/$name-1.87.jar" -o "$name-1.87.jar"
done
curl -fsSL "$base/com/tom-roush/pdfbox-android/2.0.27.0/pdfbox-android-2.0.27.0.aar" \
    -o pdfbox-android-2.0.27.0.aar
# ATENÇÃO: o tesseract4android-4.9.0.aar NÃO é o AAR original do JitPack.
# As .so de 32 bits dele foram reconstruídas com páginas de 16 KB (ver
# TESSERACT-16KB.md). Se o arquivo já existe e confere com o SHA256SUMS,
# ele é mantido. Se não existe ou não confere, este script NÃO o baixa:
# rode o rebuild descrito em TESSERACT-16KB.md e coloque o AAR aqui.
tess_expected=$(awk '$2 == "tesseract4android-4.9.0.aar" {print $1}' SHA256SUMS)
if [ -f tesseract4android-4.9.0.aar ] && [ "$(sha256sum tesseract4android-4.9.0.aar | awk '{print $1}')" = "$tess_expected" ]; then
    echo "tesseract4android-4.9.0.aar: AAR customizado (16 KB) já presente, mantido."
else
    echo "ERRO: tesseract4android-4.9.0.aar ausente ou diferente do esperado." >&2
    echo "O AAR precisa ser reconstruído com as .so de 32 bits alinhadas a 16 KB." >&2
    echo "Veja TESSERACT-16KB.md para a receita completa de rebuild." >&2
    exit 1
fi
curl -fsSL "$base/com/google/zxing/core/3.5.3/core-3.5.3.jar" -o zxing-core-3.5.3.jar
models=https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/87416418657359cb625c412a48b6e1d6d41c29bd
for language in por eng; do
    curl -fsSL "$models/$language.traineddata" -o "$language.traineddata"
done
curl -fsSL https://raw.githubusercontent.com/tesseract-ocr/tesseract/5.5.2/tessdata/pdf.ttf -o pdf.ttf
sha256sum -c SHA256SUMS
