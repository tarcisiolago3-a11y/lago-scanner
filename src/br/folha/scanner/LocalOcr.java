package br.folha.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import com.googlecode.tesseract.android.TessBaseAPI;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class LocalOcr {
    private LocalOcr() {}

    // SHA-256 esperados dos modelos de OCR (dependencies/SHA256SUMS).
    // Embutidos aqui porque SHA256SUMS não vai para o APK — só os assets.
    private static final String EXPECTED_SHA256_POR =
            "c4932b937207a9514b7514d518b931a99938c02a28a5a5a553f8599ed58b7deb";
    private static final String EXPECTED_SHA256_ENG =
            "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2";

    static String read(Context context, Bitmap bitmap) throws IOException {
        TessBaseAPI engine = open(context);
        try {
            engine.setImage(bitmap);
            String text = engine.getUTF8Text();
            return text == null ? "" : text;
        } finally {
            engine.recycle();
        }
    }

    static String readBatch(Context context, int count, PageSource source) throws IOException {
        TessBaseAPI engine = open(context);
        try {
            StringBuilder result = new StringBuilder();
            for (int index = 0; index < count; index++) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Operação cancelada");
                Bitmap page = source.load(index);
                if (page == null) throw new IOException("Página indisponível");
                try {
                    engine.setImage(page);
                    String text = engine.getUTF8Text();
                    if (text == null || text.trim().isEmpty()) continue;
                    if (result.length() > 0) result.append("\n\n");
                    result.append("Página ").append(index + 1).append("\n").append(text.trim());
                } finally { page.recycle(); }
            }
            return result.toString();
        } finally { engine.recycle(); }
    }

    interface PageSource { Bitmap load(int index) throws IOException; }

    static final class Line {
        final String text;
        final int[] bounds;

        Line(String text, int[] bounds) {
            this.text = text;
            this.bounds = bounds;
        }
    }

    static java.util.List<Line> lines(TessBaseAPI engine, Bitmap image) {
        engine.setImage(image);
        String recognized = engine.getUTF8Text();
        java.util.List<Line> result = new java.util.ArrayList<>();
        if (recognized == null || recognized.trim().isEmpty()) return result;
        com.googlecode.tesseract.android.ResultIterator iterator = engine.getResultIterator();
        if (iterator == null) return result;
        int level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE;
        try {
            iterator.begin();
            do {
                String line = iterator.getUTF8Text(level);
                int[] bounds = iterator.getBoundingBox(level);
                if (line != null && !line.trim().isEmpty() && bounds != null
                        && bounds[2] > bounds[0] && bounds[3] > bounds[1]) {
                    result.add(new Line(line.trim(), bounds));
                }
            } while (iterator.next(level));
        } finally {
            iterator.delete();
        }
        return result;
    }

    static TessBaseAPI open(Context context) throws IOException {
        File directory = new File(context.getNoBackupFilesDir(), "ocr-v1");
        File models = new File(directory, "tessdata");
        if (!models.isDirectory() && !models.mkdirs()) throw new IOException("Pasta de OCR indisponível");
        for (String name : new String[] {"por.traineddata", "eng.traineddata"}) {
            installAsset(context, models, name);
        }
        TessBaseAPI engine = new TessBaseAPI();
        if (!engine.init(directory.getAbsolutePath(), Settings.ocrLanguages())) {
            engine.recycle();
            throw new IOException("OCR indisponível");
        }
        engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
        return engine;
    }

    private static void installAsset(Context context, File models, String name) throws IOException {
        String expected = expectedSha256(name);
        File model = new File(models, name);
        if (model.isFile() && model.length() > 0 && matchesSha256(model, expected)) return;
        File temporary = File.createTempFile("model-", ".tmp", models);
        try {
            try (InputStream stream = context.getAssets().open("ocr/" + name)) {
                Files.copy(stream, temporary.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new IOException("Asset de OCR indisponível: ocr/" + name, e);
            }
            if (!matchesSha256(temporary, expected)) {
                throw new IOException("Modelo de OCR corrompido no asset: ocr/" + name
                        + " (SHA-256 divergente do esperado)");
            }
            Files.move(temporary.toPath(), model.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally { temporary.delete(); }
    }

    private static String expectedSha256(String name) throws IOException {
        if ("por.traineddata".equals(name)) return EXPECTED_SHA256_POR;
        if ("eng.traineddata".equals(name)) return EXPECTED_SHA256_ENG;
        throw new IOException("Modelo de OCR desconhecido: " + name);
    }

    private static boolean matchesSha256(File file, String expected) {
        try {
            return sha256(file).equalsIgnoreCase(expected);
        } catch (IOException e) {
            // Arquivo ilegível: trata como corrompido e reinstala abaixo.
            return false;
        }
    }

    private static String sha256(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 indisponível", e);
        }
        byte[] buffer = new byte[8192];
        try (InputStream stream = new FileInputStream(file)) {
            int read;
            while ((read = stream.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        byte[] hash = digest.digest();
        StringBuilder hex = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16));
            hex.append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }
}
