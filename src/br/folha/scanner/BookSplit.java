package br.folha.scanner;

/**
 * Divisão de uma página de livro em duas metades, a partir da linha da dobra.
 *
 * <p>A dobra chega como quatro coordenadas na página já corrigida
 * ({@code {topoX, 0, baseX, 1}}): os dois pontos onde a lombada cruza a borda
 * superior e a inferior da página. As duas metades compartilham exatamente
 * essa borda, na ordem esquerda e depois direita, e cada uma herda dois
 * cantos da página original. Lógica pura, sem dependência do Android, para
 * poder ser testada em JVM.
 */
final class BookSplit {
    private BookSplit() {}

    /** Cantos das metades esquerda e direita, na ordem usada pelo recorte. */
    static float[][] sides(float[] corners, float[] fold) {
        float[] left = {corners[0], corners[1], fold[0], fold[1], fold[2], fold[3], corners[6], corners[7]};
        float[] right = {fold[0], fold[1], corners[2], corners[3], corners[4], corners[5], fold[2], fold[3]};
        return new float[][] {left, right};
    }
}
