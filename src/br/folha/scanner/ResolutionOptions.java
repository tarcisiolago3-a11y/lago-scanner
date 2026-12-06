package br.folha.scanner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Regras para as resoluções oferecidas pelo seletor da câmera. */
final class ResolutionOptions {
    static final String AUTO = "";
    private static final long EIGHT_MEGAPIXELS = 8_000_000L;

    private ResolutionOptions() {}

    static String key(int width, int height) { return width + "x" + height; }

    static boolean aboveMinimum(int width, int height) {
        return width > 0 && height > 0 && (long) width * height > EIGHT_MEGAPIXELS;
    }

    private static long wholeMegapixels(int width, int height) {
        return Math.round((long) width * height / 1_000_000d);
    }

    static String megapixels(int width, int height) { return wholeMegapixels(width, height) + " MP"; }

    static String label(int width, int height) {
        return width + " × " + height + " · " + megapixels(width, height);
    }

    /** Mantém a maior dimensão real de cada opção de MP exibida. */
    static ArrayList<int[]> usable(List<int[]> supported) {
        ArrayList<int[]> sizes = new ArrayList<>();
        if (supported == null) return sizes;
        for (int[] size : supported) {
            if (eligible(size)) sizes.add(size);
        }
        sizes.sort(Comparator.comparingLong((int[] size) -> (long) size[0] * size[1]).reversed());
        Set<Long> megapixels = new HashSet<>();
        sizes.removeIf(size -> !megapixels.add(wholeMegapixels(size[0], size[1])));
        return sizes;
    }

    private static boolean eligible(int[] size) {
        return size != null && size.length == 2 && aboveMinimum(size[0], size[1]);
    }

    /** Migra tamanhos equivalentes salvos e volta ao automático se o tamanho deixou de ser oferecido. */
    static int[] find(String saved, List<int[]> supported, List<int[]> available) {
        if (saved == null || saved.isEmpty() || supported == null) return null;
        for (int[] size : supported) {
            if (!eligible(size) || !key(size[0], size[1]).equals(saved)) continue;
            long savedMegapixels = wholeMegapixels(size[0], size[1]);
            for (int[] choice : available) {
                if (wholeMegapixels(choice[0], choice[1]) == savedMegapixels) return choice;
            }
        }
        return null;
    }

    /** Aviso quando a exportação reduz a foto; null se o detalhe todo é aproveitado. */
    static String exportNote(int width, int height, int exportLimit) {
        return Math.max(width, height) > exportLimit ? "Exporta com até " + exportLimit + " px" : null;
    }
}
