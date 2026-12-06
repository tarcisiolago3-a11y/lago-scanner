package br.folha.scanner;

import android.graphics.*;
import java.io.*;

final class ImageExport {
    static void jpeg(Bitmap image, OutputStream out, int quality) throws IOException {
        if (!image.compress(Bitmap.CompressFormat.JPEG, quality, out)) throw new IOException("Falha ao gravar JPEG");
    }

    static void vertical(File output, int count, LocalOcr.PageSource thumbnails, LocalOcr.PageSource pages) throws IOException {
        double[] ratios = new double[count];
        double total = 0;
        for (int i = 0; i < count; i++) {
            Bitmap image = thumbnails.load(i);
            ratios[i] = image.getHeight() / (double) image.getWidth();
            total += ratios[i];
            image.recycle();
        }
        int width = (int) Math.min(1280, Math.min(Math.sqrt(4000000 / total), (16000d - count) / total));
        if (width < 1 || count == 0) throw new IOException("Montagem muito longa");
        int height = 0;
        int[] ends = new int[count];
        for (int i = 0; i < count; i++) ends[i] = height += Math.max(1, (int) Math.round(width * ratios[i]));
        Bitmap sheet = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try (OutputStream out = new FileOutputStream(output)) {
            Canvas canvas = new Canvas(sheet);
            canvas.drawColor(Color.WHITE);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            for (int i = 0; i < count; i++) {
                Bitmap image = pages.load(i);
                try {
                    canvas.drawBitmap(image, null, new Rect(0, i == 0 ? 0 : ends[i-1], width, ends[i]), paint);
                } finally { image.recycle(); }
            }
            jpeg(sheet, out, Settings.jpegQuality());
        } finally { sheet.recycle(); }
    }

    static void card(File output, LocalOcr.PageSource sides) throws IOException {
        android.graphics.pdf.PdfDocument pdf = new android.graphics.pdf.PdfDocument();
        try (OutputStream out = new FileOutputStream(output)) {
            android.graphics.pdf.PdfDocument.Page page = pdf.startPage(
                    new android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create());
            try {
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);
                for (int i = 0; i < 2; i++) {
                    Bitmap side = sides.load(i);
                    try {
                        float scale = Math.min(243f / side.getWidth(), 154f / side.getHeight());
                        float w = side.getWidth() * scale, h = side.getHeight() * scale;
                        float y = 320 + i * 192;
                        canvas.drawBitmap(side, null, new RectF((595-w)/2, y-h/2, (595+w)/2, y+h/2), new Paint(Paint.FILTER_BITMAP_FLAG));
                    } finally { side.recycle(); }
                }
            } finally { pdf.finishPage(page); }
            pdf.writeTo(out);
        } finally { pdf.close(); }
    }
}
