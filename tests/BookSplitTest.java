package br.folha.scanner;

public final class BookSplitTest {
    public static void main(String[] args) {
        splitsACenteredFoldIntoEqualHalves();
        sharesASlantedFoldBetweenBothSides();
        keepsTheOuterCornersOfEachSide();
        System.out.println("Divisão de página de livro passou.");
    }

    private static void splitsACenteredFoldIntoEqualHalves() {
        float[] page = {0, 0, 1, 0, 1, 1, 0, 1};
        float[] fold = {.5f, 0, .5f, 1};
        float[][] sides = BookSplit.sides(page, fold);
        check(close(sides[0], new float[]{0, 0, .5f, 0, .5f, 1, 0, 1}), "A metade esquerda deve ir do canto à dobra.");
        check(close(sides[1], new float[]{.5f, 0, 1, 0, 1, 1, .5f, 1}), "A metade direita deve ir da dobra ao canto.");
    }

    private static void sharesASlantedFoldBetweenBothSides() {
        float[] page = {0, 0, 1, 0, 1, 1, 0, 1};
        float[] fold = {.38f, 0, .5f, 1};
        float[][] sides = BookSplit.sides(page, fold);
        check(close(sides[0], new float[]{0, 0, .38f, 0, .5f, 1, 0, 1}), "A dobra inclinada deve fechar a esquerda.");
        check(close(sides[1], new float[]{.38f, 0, 1, 0, 1, 1, .5f, 1}), "A dobra inclinada deve abrir a direita.");
        check(sides[0][2] == sides[1][0] && sides[0][3] == sides[1][1]
                && sides[0][4] == sides[1][6] && sides[0][5] == sides[1][7],
                "As duas metades devem compartilhar a borda da dobra.");
    }

    private static void keepsTheOuterCornersOfEachSide() {
        float[] page = {.1f, .2f, .9f, .1f, .8f, .9f, .2f, .8f};
        float[] fold = {.5f, 0, .45f, 1};
        float[][] sides = BookSplit.sides(page, fold);
        check(sides[0][0] == .1f && sides[0][1] == .2f && sides[0][6] == .2f && sides[0][7] == .8f,
                "A esquerda herda os cantos esquerdo superior e inferior.");
        check(sides[1][2] == .9f && sides[1][3] == .1f && sides[1][4] == .8f && sides[1][5] == .9f,
                "A direita herda os cantos direito superior e inferior.");
    }

    private static boolean close(float[] actual, float[] expected) {
        if (actual.length != expected.length) return false;
        for (int i = 0; i < actual.length; i++) if (Math.abs(actual[i] - expected[i]) > 1e-6f) return false;
        return true;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
