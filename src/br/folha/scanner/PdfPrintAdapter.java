package br.folha.scanner;

import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class PdfPrintAdapter extends PrintDocumentAdapter {
    private final File source;
    private final int count;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    PdfPrintAdapter(File source, int count) {
        this.source = source;
        this.count = count;
    }

    @Override public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                                   CancellationSignal cancellation, LayoutResultCallback callback, Bundle extras) {
        if (cancellation.isCanceled()) { callback.onLayoutCancelled(); return; }
        PrintDocumentInfo info = new PrintDocumentInfo.Builder("Lago.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(count).build();
        callback.onLayoutFinished(info, !newAttributes.equals(oldAttributes));
    }

    @Override public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
                                  CancellationSignal cancellation, WriteResultCallback callback) {
        worker.execute(() -> {
            File subset = null;
            try (FileOutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(destination)) {
                if (cancellation.isCanceled()) { callback.onWriteCancelled(); return; }
                BitSet selected = new BitSet(count);
                for (PageRange range : pages) {
                    int start = Math.max(0, range.getStart());
                    if (start < count) selected.set(start, Math.min(range.getEnd(), count - 1) + 1);
                }
                if (selected.isEmpty()) throw new IOException("Nenhuma página selecionada");
                File file = source;
                if (selected.cardinality() < count) {
                    subset = File.createTempFile("print-pages-", ".pdf", source.getParentFile());
                    PdfTools.extractSelected(source, selected.stream().toArray(), subset);
                    file = subset;
                }
                if (cancellation.isCanceled()) { callback.onWriteCancelled(); return; }
                Files.copy(file.toPath(), output);
                output.flush();
                if (cancellation.isCanceled()) callback.onWriteCancelled();
                else callback.onWriteFinished(Arrays.copyOf(pages, pages.length));
            } catch (IOException | RuntimeException exception) {
                android.util.Log.w("Folha", "Falha ao preparar a impressão", exception);
                if (cancellation.isCanceled()) callback.onWriteCancelled();
                else callback.onWriteFailed("Não foi possível preparar o PDF para impressão.");
            } finally {
                if (subset != null) subset.delete();
            }
        });
    }

    @Override public void onFinish() {
        worker.execute(source::delete);
        worker.shutdown();
    }
}
