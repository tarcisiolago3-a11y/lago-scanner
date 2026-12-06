package br.folha.scanner;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Backup manual dos lotes (1.55, P7): exporta todos os documentos
 * (fotos + batch.json) para um .zip escolhido pelo usuário e restaura
 * lotes de um .zip. É a saída manual de segurança — o app não faz backup
 * automático (allowBackup=false) e nenhum lote sai do aparelho sozinho.
 *
 * <p>Lógica pura, sem nada de Android além do Log, para poder ser testada
 * em JVM (BatchBackupTest). O .zip é a árvore de {@code recent-batches}:
 * cada entrada é {@code <id-do-lote>/<arquivo>}. Temporários (*.tmp) não
 * entram no backup. Na restauração, cada lote é validado com
 * {@link BatchStore#load(String)} antes de entrar: lote inválido é
 * ignorado, lote que já existe é mantido (não é sobrescrito).
 */
final class BatchBackup {
    private BatchBackup() {}

    /** Teto por arquivo no zip (proteção contra zip bomb). */
    static final long MAX_ENTRY_BYTES = 100L * 1024 * 1024;
    /** Teto total do zip na restauração. */
    static final long MAX_TOTAL_BYTES = 1024L * 1024 * 1024;

    /** Nome sugerido do arquivo de backup, ex.: "Lago-backup-20261206.zip". */
    static String fileName(long time) {
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyyMMdd");
        return "Lago-backup-" + format.format(new java.util.Date(time)) + ".zip";
    }

    /**
     * Escreve todos os lotes de {@code root} num .zip. Devolve quantos
     * lotes entraram. Temporários (*.tmp) e o diretório de staging da
     * restauração não entram.
     */
    static int writeZip(File root, File output) throws IOException {
        File[] directories = root.listFiles(File::isDirectory);
        int batches = 0;
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output))) {
            if (directories != null) for (File directory : directories) {
                if (directory.getName().startsWith(".")) continue;
                File[] files = directory.listFiles();
                if (files == null) continue;
                boolean included = false;
                for (File file : files) {
                    if (!file.isFile() || file.getName().endsWith(".tmp")) continue;
                    try (InputStream in = new FileInputStream(file)) {
                        zip.putNextEntry(new ZipEntry(directory.getName() + "/" + file.getName()));
                        copy(in, zip);
                        zip.closeEntry();
                    }
                    included = true;
                }
                if (included) batches++;
            }
        }
        return batches;
    }

    /** Resultado da restauração: quantos lotes voltaram, quantos já existiam e quantos foram ignorados. */
    static final class RestoreResult {
        final int restored;
        final int skipped;
        final int ignored;
        RestoreResult(int restored, int skipped, int ignored) {
            this.restored = restored;
            this.skipped = skipped;
            this.ignored = ignored;
        }
    }

    /**
     * Restaura lotes de um .zip para {@code root}. Cada lote é desempacotado
     * num diretório temporário e validado com {@code store.load} antes de
     * entrar; lote inválido é ignorado e lote que já existe é mantido.
     * Entradas fora do padrão {@code <uuid>/<arquivo>} são ignoradas.
     */
    static RestoreResult restoreZip(File zip, File root, BatchStore store) throws IOException {
        File staging = new File(root.getParentFile(), ".restore-staging");
        deleteTree(staging);
        if (!staging.mkdirs()) throw new IOException("Não foi possível preparar a restauração");
        int restored = 0, skipped = 0, ignored = 0;
        try {
            long total = 0;
            try (ZipInputStream in = new ZipInputStream(new FileInputStream(zip))) {
                ZipEntry entry;
                while ((entry = in.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (entry.isDirectory()) continue;
                    String[] parts = validEntry(name);
                    // Entrada fora do padrão <uuid>/<arquivo>: ignorada em
                    // silêncio — não é um lote, não conta como ignorado.
                    if (parts == null) continue;
                    File target = new File(new File(staging, parts[0]), parts[1]);
                    if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs()) {
                        throw new IOException("Não foi possível preparar a restauração");
                    }
                    long written = copyCapped(in, new FileOutputStream(target), MAX_ENTRY_BYTES);
                    total += written;
                    if (total > MAX_TOTAL_BYTES) throw new IOException("Backup grande demais");
                }
            }
            File[] directories = staging.listFiles(File::isDirectory);
            if (directories != null) for (File directory : directories) {
                String id = directory.getName();
                File existing = new File(root, id);
                if (existing.isDirectory()) {
                    skipped++;
                    continue;
                }
                try {
                    new BatchStore(staging).load(id);
                    Files.move(directory.toPath(), existing.toPath(), StandardCopyOption.ATOMIC_MOVE);
                    restored++;
                } catch (IOException | RuntimeException failure) {
                    android.util.Log.w("Folha", "Lote ignorado na restauração: " + id, failure);
                    ignored++;
                }
            }
            return new RestoreResult(restored, skipped, ignored);
        } finally {
            deleteTree(staging);
        }
    }

    /** {@code [id, arquivo]} quando a entrada é {@code <uuid>/<arquivo>} seguro; null quando não é. */
    private static String[] validEntry(String name) {
        int slash = name.indexOf('/');
        if (slash <= 0 || name.indexOf('/', slash + 1) >= 0) return null;
        String id = name.substring(0, slash);
        String file = name.substring(slash + 1);
        if (!id.matches("[a-f0-9-]{36}")) return null;
        if (file.isEmpty() || file.contains("..") || file.contains("/") || file.contains("\\")) return null;
        return new String[]{id, file};
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) >= 0) out.write(buffer, 0, read);
    }

    /** Copia com teto; lança quando o arquivo passa do teto. */
    private static long copyCapped(InputStream in, OutputStream out, long cap) throws IOException {
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        try {
            while ((read = in.read(buffer)) >= 0) {
                total += read;
                if (total > cap) throw new IOException("Arquivo grande demais no backup");
                out.write(buffer, 0, read);
            }
            return total;
        } finally {
            out.close();
        }
    }

    private static void deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }
}
