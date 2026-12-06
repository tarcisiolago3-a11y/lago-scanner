package br.folha.scanner;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Backup manual dos lotes (1.55, P7): nome do arquivo, zip/restauração
 * de um lote real, lote que já existe não é sobrescrito, lote inválido é
 * ignorado e entrada fora do padrão é ignorada em silêncio.
 */
public final class BatchBackupTest {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("batchbackup-test").toFile();
        File target = Files.createTempDirectory("batchbackup-restore").toFile();
        try {
            check(BatchBackup.fileName(1796251200000L).matches("Lago-backup-\\d{8}\\.zip"),
                    "fileName() é Lago-backup-AAAAMMDD.zip, saiu " + BatchBackup.fileName(1796251200000L));

            // Lote real: 1 página, zip com 1 lote, restauração volta o lote.
            BatchStore store = new BatchStore(root);
            File photo = photo(root, "foto.jpg");
            float[] corners = {0.1f, 0.2f, 0.9f, 0.15f, 0.95f, 0.85f, 0.05f, 0.9f};
            BatchStore.Batch batch = store.createSingle(photo,
                    new BatchStore.Edit(corners, 0, ScanFilters.CLEAN));
            batch = store.rename(batch, "Prova de história");
            File zip = new File(root.getParentFile(), "backup.zip");
            check(BatchBackup.writeZip(root, zip) == 1, "writeZip() de 1 lote devolve 1.");
            check(zip.length() > 0, "O .zip não está vazio.");
            BatchStore targetStore = new BatchStore(target);
            BatchBackup.RestoreResult first = BatchBackup.restoreZip(zip, target, targetStore);
            check(first.restored == 1 && first.skipped == 0 && first.ignored == 0,
                    "Primeira restauração devia ter restored=1, saiu " + first.restored + "/"
                            + first.skipped + "/" + first.ignored);
            BatchStore.Batch restored = targetStore.load(batch.id());
            check(restored.title.equals("Prova de história"), "Título sobrevive ao backup/restauração.");
            check(restored.pages.size() == 1, "A página sobrevive ao backup/restauração.");
            check(restored.pages.get(0).source.isFile(),
                    "A foto sobrevive ao backup/restauração.");

            // Restaurar de novo: o lote já existe e não é sobrescrito.
            BatchBackup.RestoreResult again = BatchBackup.restoreZip(zip, target, targetStore);
            check(again.restored == 0 && again.skipped == 1 && again.ignored == 0,
                    "Segunda restauração devia ter skipped=1, saiu " + again.restored + "/"
                            + again.skipped + "/" + again.ignored);

            // Lote inválido no zip (batch.json lixo) é ignorado, não quebra.
            File badZip = new File(root.getParentFile(), "bad.zip");
            String badId = UUID.randomUUID().toString();
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(badZip))) {
                out.putNextEntry(new ZipEntry(badId + "/batch.json"));
                out.write("isto não é json".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
                out.putNextEntry(new ZipEntry(badId + "/foto.jpg"));
                out.write(new byte[]{(byte) 0xFF, (byte) 0xD8});
                out.closeEntry();
                // Entrada fora do padrão <uuid>/<arquivo>: ignorada em silêncio.
                out.putNextEntry(new ZipEntry("solto.txt"));
                out.write("nada".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
            BatchBackup.RestoreResult bad = BatchBackup.restoreZip(badZip, target, targetStore);
            check(bad.restored == 0 && bad.skipped == 0 && bad.ignored == 1,
                    "Lote inválido devia ter ignored=1, saiu " + bad.restored + "/"
                            + bad.skipped + "/" + bad.ignored);
            check(!new File(target, badId).isDirectory(),
                    "Lote inválido não pode ficar no diretório de destino.");

            System.out.println("BatchBackup: nome, zip/restauração, já existente, inválido e entrada solta passaram.");
        } finally {
            deleteTree(root);
            deleteTree(target);
        }
    }

    private static File photo(File root, String name) throws IOException {
        File file = new File(root, name);
        Files.write(file.toPath(), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 1, 2, 3});
        return file;
    }

    private static void deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
