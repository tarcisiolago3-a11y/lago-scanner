package br.folha.scanner;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.pdf.models.selection.SelectionBoundary;
import android.graphics.pdf.models.selection.PageSelection;
import android.graphics.pdf.content.PdfPageTextContent;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class PdfPreview {
    private PdfPreview() {}

    /** Tamanho máximo de PDF aceito na importação (200 MB). */
    static final long MAX_PDF_BYTES = 200L * 1024 * 1024;

    /** Intervalo entre verificações de espaço durante a cópia (8 MB). */
    private static final long SPACE_CHECK_INTERVAL_BYTES = 8L * 1024 * 1024;

    static File copy(ContentResolver resolver, Uri source, File cache) throws IOException {
        long sourceSize = querySize(resolver, source);
        if (sourceSize > MAX_PDF_BYTES) {
            throw new IOException("PDF muito grande (máximo 200 MB).");
        }
        if (sourceSize >= 0 && !StorageSpace.hasSpace(cache, sourceSize)) {
            throw new IOException("Espaço insuficiente: são necessários "
                    + StorageSpace.formatSize(sourceSize) + " livres para abrir este PDF.");
        }
        File target = File.createTempFile("pdf-preview-", ".pdf", cache);
        boolean complete = false;
        try (InputStream input = resolver.openInputStream(source);
                FileOutputStream output = new FileOutputStream(target)) {
            if (input == null) throw new IOException("PDF indisponível");
            byte[] buffer = new byte[32768];
            int size;
            long copied = 0;
            long nextSpaceCheck = SPACE_CHECK_INTERVAL_BYTES;
            while ((size = input.read(buffer)) != -1) {
                output.write(buffer, 0, size);
                copied += size;
                if (copied > MAX_PDF_BYTES) {
                    throw new IOException("PDF muito grande (máximo 200 MB).");
                }
                if (sourceSize < 0 && copied >= nextSpaceCheck) {
                    // Tamanho da fonte desconhecido: usa o tamanho copiado
                    // até aqui como referência de espaço necessário.
                    if (!StorageSpace.hasSpace(cache, copied)) {
                        throw new IOException("Espaço insuficiente: são necessários "
                                + StorageSpace.formatSize(copied)
                                + " livres para abrir este PDF.");
                    }
                    nextSpaceCheck += SPACE_CHECK_INTERVAL_BYTES;
                }
            }
            complete = true;
        } finally {
            if (!complete) target.delete();
        }
        return target;
    }

    /** Tamanho da fonte em bytes, ou -1 quando desconhecido. */
    private static long querySize(ContentResolver resolver, Uri source) {
        try (Cursor cursor = resolver.query(source,
                new String[] { OpenableColumns.SIZE }, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (column >= 0) return cursor.getLong(column);
            }
        } catch (RuntimeException ignored) {
            // Provedor sem suporte a SIZE ou sem permissão: segue sem o tamanho.
        }
        return -1;
    }

    static String selectText(File file, int index, PointF start, PointF stop) throws IOException {
        if (android.os.Build.VERSION.SDK_INT < 35) return "";
        try (PdfRenderer document = openRenderer(file); PdfRenderer.Page page = document.openPage(index)) {
            Point first = toPoint(page, start);
            Point last = toPoint(page, stop);
            PageSelection selection = page.selectContent(new SelectionBoundary(first), new SelectionBoundary(last));
            if (selection == null && !first.equals(last)) {
                selection = page.selectContent(new SelectionBoundary(last), new SelectionBoundary(first));
            }
            if (selection == null) return "";
            StringBuilder result = new StringBuilder();
            for (PdfPageTextContent content : selection.getSelectedTextContents()) {
                if (result.length() > 0) result.append('\n');
                result.append(content.getText());
            }
            return result.toString();
        }
    }

    private static Point toPoint(PdfRenderer.Page page, PointF normalized) {
        return new Point(Math.min(page.getWidth() - 1, Math.round(normalized.x * page.getWidth())),
                Math.min(page.getHeight() - 1, Math.round(normalized.y * page.getHeight())));
    }

    private static PdfRenderer openRenderer(File file) throws IOException {
        ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            return new PdfRenderer(descriptor);
        } catch (IOException | RuntimeException exception) {
            descriptor.close();
            throw exception;
        }
    }

    static Page render(File file, int index, int limit) throws IOException {
        try (PdfRenderer document = openRenderer(file);
                PdfRenderer.Page page = document.openPage(index)) {
            float scale = limit / (float) Math.max(page.getWidth(), page.getHeight());
            Bitmap image = Bitmap.createBitmap(Math.max(1, Math.round(page.getWidth() * scale)),
                    Math.max(1, Math.round(page.getHeight() * scale)), Bitmap.Config.ARGB_8888);
            image.eraseColor(Color.WHITE);
            page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return new Page(image, document.getPageCount());
        }
    }

    static final class Page {
        final Bitmap image;
        final int count;
        Page(Bitmap image, int count) { this.image = image; this.count = count; }
    }
}
