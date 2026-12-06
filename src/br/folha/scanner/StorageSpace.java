package br.folha.scanner;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * Utilitário de espaço livre em disco, reutilizável pelas exportações
 * (lote, PDF, imagens) e pela abertura de PDFs.
 *
 * Não depende de nenhuma API do Android além de {@link File}; por isso
 * pode ser testado numa JVM comum.
 */
final class StorageSpace {
    private StorageSpace() {}

    /** Margem de segurança exigida além do tamanho necessário. */
    static final long SAFETY_MARGIN_BYTES = 16L * 1024 * 1024;

    /**
     * Indica se {@code directory} tem espaço utilizável suficiente para
     * {@code neededBytes}, exigindo ainda a margem de segurança.
     */
    static boolean hasSpace(File directory, long neededBytes) {
        if (directory == null) return false;
        long needed = Math.max(0, neededBytes);
        // Evita overflow de needed + margem quando needed é enorme.
        if (needed > Long.MAX_VALUE - SAFETY_MARGIN_BYTES) return false;
        return directory.getUsableSpace() >= needed + SAFETY_MARGIN_BYTES;
    }

    /**
     * Lança {@link IOException} quando não há espaço suficiente, com
     * mensagem em português indicando o tamanho necessário.
     */
    static void requireSpace(File directory, long neededBytes) throws IOException {
        if (!hasSpace(directory, neededBytes)) {
            throw new IOException("Espaço insuficiente: são necessários "
                    + formatSize(neededBytes) + " livres.");
        }
    }

    /**
     * Formata um tamanho em português, ex.: "500 MB", "1,2 GB".
     * Usa uma casa decimal e remove o ",0" quando o valor é inteiro.
     */
    static String formatSize(long bytes) {
        long value = Math.max(0, bytes);
        if (value < 1024) return value + " B";
        double amount;
        String unit;
        if (value < 1024L * 1024) {
            amount = value / 1024.0;
            unit = "KB";
        } else if (value < 1024L * 1024 * 1024) {
            amount = value / (1024.0 * 1024);
            unit = "MB";
        } else {
            amount = value / (1024.0 * 1024 * 1024);
            unit = "GB";
        }
        String text = String.format(Locale.forLanguageTag("pt-BR"), "%.1f", amount);
        if (text.endsWith(",0")) text = text.substring(0, text.length() - 2);
        return text + " " + unit;
    }
}
