package br.folha.scanner;

import java.util.Arrays;
import java.util.List;

public final class ResolutionOptionsTest {
    public static void main(String[] args) {
        List<int[]> supported = Arrays.asList(
                new int[]{4000, 3000}, new int[]{4000, 2000}, new int[]{4000, 2250},
                new int[]{4032, 3024}, new int[]{4000, 2250}, new int[]{4050, 2000},
                new int[]{3264, 2448}, new int[]{1920, 1080}, new int[]{8000, 6000},
                null, new int[]{0, 6000}, new int[]{6000});
        List<int[]> available = ResolutionOptions.usable(supported);
        check(available.size() == 4, "A lista deve conter apenas 48, 12, 9 e 8 MP.");
        check(Arrays.equals(available.get(0), new int[]{8000, 6000}), "Ordena pelo total de pixels.");
        check(Arrays.equals(available.get(1), new int[]{4032, 3024}), "Mantém a maior opção de 12 MP.");
        check(Arrays.equals(available.get(2), new int[]{4000, 2250}), "Mantém a maior opção de 9 MP.");
        check(Arrays.equals(available.get(3), new int[]{4050, 2000}), "Mantém a opção de 8 MP acima do limite.");
        check(ResolutionOptions.label(4000, 3000).equals("4000 × 3000 · 12 MP"), "Rótulo com dimensões.");
        check(ResolutionOptions.megapixels(4050, 2000).equals("8 MP"), "Um tamanho acima do limite aparece como 8 MP.");
        check(ResolutionOptions.megapixels(1920, 1080).equals("2 MP"), "Relatório de captura com MP inteiros.");
        check(ResolutionOptions.usable(Arrays.asList(new int[]{4000, 2000}, new int[]{3264, 2448})).isEmpty(),
                "Não lista 8 MP exatos nem tamanhos menores.");
        check(ResolutionOptions.usable(Arrays.asList(new int[]{4050, 2000})).size() == 1,
                "Mostra um único tamanho acima do limite.");
        check(ResolutionOptions.usable(null).isEmpty(), "Lista indisponível.");
        check(Arrays.equals(ResolutionOptions.find("4000x3000", supported, available), new int[]{4032, 3024}),
                "Migra uma configuração para a maior opção com os mesmos MP exibidos.");
        check(ResolutionOptions.find("4000x2000", supported, available) == null, "Migra 8 MP para Automática.");
        check(ResolutionOptions.find("6000x4000", supported, available) == null,
                "Resolução indisponível volta ao modo Automática.");
        check(ResolutionOptions.find(ResolutionOptions.AUTO, supported, available) == null, "Preserva o modo Automática.");
        check(ResolutionOptions.exportNote(4000, 3000, 2600).equals("Exporta com até 2600 px"),
                "Mostra o limite de exportação.");
        check(ResolutionOptions.exportNote(4000, 3000, 4800) == null, "Sem aviso quando a foto cabe no limite.");
        System.out.println("Todos os testes do seletor de resolução passaram.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
