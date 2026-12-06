package br.folha.scanner;

/**
 * Migração do filtro padrão (1.48): o filtro passou a ser guardado pelo NOME;
 * o inteiro antigo (ordem pré-1.48) é convertido uma única vez pela ordem
 * antiga conhecida. A ordem nova é Papel limpo, Preto e branco, Original,
 * Realçar, Alto contraste, Clarear, Papel quente, Tinta azul, Cinza,
 * Invertido, Sombras suaves — e PB Documento por último, desde a 1.50,
 * Colorido por último, desde a 1.51, Realce avançado por último, desde a
 * 1.52, PB Adaptativo, Cinza (luma), Colorido Adaptativo e Nitidez por
 * último, desde a 1.56.
 */
public final class FilterMigrationTest {
    public static void main(String[] args) {
        newOrder();
        legacyIndicesMigrate();
        legacyOutOfRangeDefaultsToClean();
        System.out.println("Migração do filtro padrão passou.");
    }

    private static void newOrder() {
        ScanFilters[] values = ScanFilters.values();
        String[] expected = {"CLEAN", "BLACK_WHITE", "ORIGINAL", "ENHANCE", "HIGH_CONTRAST",
                "LIGHTEN", "WARM", "INK_BLUE", "GRAY", "INVERT", "SHADOW", "PB_DOCUMENT", "COLORIDO",
                "REALCE_AVANCADO", "PB_ADAPTATIVO", "CINZA", "COLORIDO_ADAPTATIVO", "NITIDEZ"};
        check(values.length == expected.length, "A ordem nova deve ter 18 filtros.");
        for (int i = 0; i < expected.length; i++) {
            check(values[i].name().equals(expected[i]),
                    "Filtro na posição " + i + " deve ser " + expected[i] + " (é " + values[i].name() + ").");
        }
        check(values[1] == ScanFilters.BLACK_WHITE, "Preto e branco deve ser o 2º filtro.");
        check(values[0] == ScanFilters.CLEAN, "Papel limpo continua sendo o padrão (1º).");
    }

    private static void legacyIndicesMigrate() {
        String[] expected = {"CLEAN", "ORIGINAL", "ENHANCE", "HIGH_CONTRAST", "LIGHTEN",
                "WARM", "INK_BLUE", "GRAY", "BLACK_WHITE", "INVERT", "SHADOW"};
        for (int i = 0; i < expected.length; i++) {
            check(Settings.filterFromLegacyIndex(i).name().equals(expected[i]),
                    "Índice antigo " + i + " deve migrar para " + expected[i] + ".");
        }
    }

    private static void legacyOutOfRangeDefaultsToClean() {
        check(Settings.filterFromLegacyIndex(-1) == ScanFilters.CLEAN, "Índice antigo -1 migra para Papel limpo.");
        check(Settings.filterFromLegacyIndex(11) == ScanFilters.CLEAN, "Índice antigo 11 migra para Papel limpo.");
        check(Settings.filterFromLegacyIndex(99) == ScanFilters.CLEAN, "Índice antigo 99 migra para Papel limpo.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
