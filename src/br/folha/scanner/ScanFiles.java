package br.folha.scanner;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

public final class ScanFiles extends ContentProvider {
    private static final Uri ROOT = Uri.parse("content://br.folha.scanner.files");
    private static final String PRIVATE_FILE = "(capture-(edited-)?[0-9a-f-]+\\.jpg|Folha-(pagina|documento|lote)-[0-9a-f-]+\\.pdf)";

    static Uri uri(String filename) { return ROOT.buildUpon().appendPath(filename).build(); }

    static Uri namedPdf(String filename, String displayName) {
        return uri(filename).buildUpon().appendQueryParameter("name", displayName).build();
    }

    /**
     * Arquivo servido pelo provedor (1.55, P10): vive em filesDir/shared,
     * não no cache — o sistema pode varrer o cache a qualquer momento e a
     * limpeza de órfãos apagava o compartilhado com mais de 24 h, então
     * um compartilhamento adiado (o app de destino lê quando o usuário
     * escolhe) podia chegar com o arquivo sumido. O diretório interno
     * nunca é varrido pelo sistema; a limpeza de 24 h continua valendo
     * para ele (ver MainActivity.cleanOrphanCache).
     */
    static File temporary(android.content.Context context, String filename) {
        if (filename == null || !filename.matches(PRIVATE_FILE)) throw new IllegalArgumentException("Arquivo desconhecido");
        File shared = new File(context.getFilesDir(), "shared");
        shared.mkdirs();
        return new File(shared, filename);
    }

    @Override public boolean onCreate() { return true; }

    private File file(Uri uri) {
        if (uri.getPathSegments().size() != 1) throw new IllegalArgumentException("Arquivo desconhecido");
        return temporary(getContext(), uri.getLastPathSegment());
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.parseMode(mode));
    }

    @Override public String getType(Uri uri) {
        return file(uri).getName().endsWith(".pdf") ? "application/pdf" : "image/jpeg";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File file = file(uri);
        String[] columns = projection == null
                ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor result = new MatrixCursor(columns);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String column : columns) {
            Object value = null;
            if (OpenableColumns.DISPLAY_NAME.equals(column)) {
                String name = file.getName();
                String displayName = uri.getQueryParameter("name");
                value = displayName != null && name.endsWith(".pdf") ? displayName
                        : name.startsWith("Folha-pagina-") ? "Lago-pagina.pdf"
                        : name.startsWith("Folha-documento-") ? "Lago-documento.pdf"
                        : name.startsWith("Folha-lote-") ? "Lago-lote.pdf" : name;
            }
            if (OpenableColumns.SIZE.equals(column)) value = file.length();
            row.add(value);
        }
        return result;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
