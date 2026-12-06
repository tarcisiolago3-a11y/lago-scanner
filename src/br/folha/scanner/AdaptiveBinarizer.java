package br.folha.scanner;

/**
 * Limiar adaptativo de Bradley em streaming (PB Adaptativo, 1.56),
 * implementação própria inspirada no ThresholdIntegral do CamScanner
 * 7.30.5 (scanet::ThresholdIntegral @ 0x33e44, relatório Hopper §3.4):
 * imagem integral em float32 (o mesmo CV_32F do nativo), pixel é tinta
 * se valor &lt; 0,85 × média local da janela, senão é papel; saída
 * binária 0/255 sobre grayscale 8-bit.
 *
 * O fator 0,85 é o parâmetro recuperado do nativo (constante d0 = 0.85
 * em dewarp.cpp:149) e é usado exatamente. O raio da janela é o parâmetro
 * inteiro da função nativa e NÃO foi recuperado — aqui ele é
 * max(8, minDim/16): a janela tem que ser bem maior que o traço (para a
 * média local medir o papel, não a tinta) e bem menor que a variação da
 * iluminação (para acompanhar sombra e luz desigual). Para uma foto de
 * documento de 3000 px no lado menor, o raio é 187 px (janela 375×375);
 * para a prévia de 480 px, 30 px. Fica em constante nomeada para ajuste
 * futuro.
 *
 * Em streaming para não copiar a imagem inteira (o padrão do app): a
 * integral é um ring buffer de 2·raio+3 linhas — para emitir a linha y
 * é preciso ter alimentado até y+raio, e a linha mais antiga retida é
 * y−raio; nada além disso é guardado. As linhas em cinza NÃO são
 * guardadas: o chamador relê a linha do Bitmap na hora de emitir (uma
 * leitura de linha por linha, barata). A integral em float32 segue o
 * nativo; o erro de arredondamento na soma da janela é desprezível para
 * o limiar — tinta e papel ficam longe de 0,85 × média local, então um
 * erro de poucos níveis na média não vira a decisão, exceto em pixels
 * exatamente na fronteira (visualmente irrelevantes).
 */
final class AdaptiveBinarizer {
    /** Fator do limiar de Bradley (do nativo, exato). */
    static final double THRESHOLD_FACTOR = 0.85;
    /** Divisor da menor dimensão para o raio da janela (raio = max(8, minDim/16)). */
    static final int WINDOW_DIVISOR = 16;
    /** Raio mínimo da janela (evita janela degenerada em imagem minúscula). */
    static final int MIN_RADIUS = 8;

    /** Raio da janela do limiar adaptativo por minDim. */
    static int windowRadius(int minDim) {
        return Math.max(MIN_RADIUS, minDim / WINDOW_DIVISOR);
    }

    /** Um pixel é tinta (0) quando está abaixo de 0,85 × média local; senão, papel (255). */
    static int thresholdPixel(int value, float localMean) {
        return value < THRESHOLD_FACTOR * localMean ? 0 : 255;
    }

    private final int width;
    private final int height;
    private final int radius;
    /** Ring buffer de linhas da imagem integral (cada linha tem width+1 colunas, com zero à esquerda). */
    private final float[][] integral;
    /** Linhas da imagem já alimentadas. */
    private int fedRows;

    AdaptiveBinarizer(int width, int height, int radius) {
        this.width = width;
        this.height = height;
        this.radius = radius;
        // 2·raio+2 linhas retidas no pior caso + 1 de folga contra aliasing do módulo.
        integral = new float[2 * radius + 3][width + 1];
        fedRows = 0;
    }

    /**
     * Alimenta a linha {@code y} em cinza (valores 0–255). A linha
     * integral y+1 é calculada a partir da integral y e da linha; o
     * array não é retido.
     */
    void feedRow(int y, int[] grayRow) {
        float[] prev = integral[y % integral.length];
        float[] cur = integral[(y + 1) % integral.length];
        float run = 0;
        cur[0] = 0;
        for (int x = 0; x < width; x++) {
            run += grayRow[x];
            cur[x + 1] = prev[x + 1] + run;
        }
        fedRows = y + 1;
    }

    /** Verdadeiro quando a linha de saída {@code y} já pode ser calculada. */
    boolean canOutput(int y) {
        return fedRows > y + radius || fedRows >= height;
    }

    /**
     * Escreve a linha de saída {@code y} em {@code out} (pixels ARGB 0
     * ou 255), a partir da linha em cinza {@code grayRow}. Exige
     * {@link #canOutput(int)} — as linhas até y+raio já foram
     * alimentadas. A janela é cortada nas bordas da imagem (a média é
     * sobre os pixels que existem).
     */
    void outputRow(int y, int[] grayRow, int[] out) {
        int y0 = Math.max(0, y - radius), y1 = Math.min(height - 1, y + radius);
        float[] top = integral[y0 % integral.length];
        float[] bottom = integral[(y1 + 1) % integral.length];
        for (int x = 0; x < width; x++) {
            int x0 = Math.max(0, x - radius), x1 = Math.min(width - 1, x + radius);
            float sum = bottom[x1 + 1] - top[x1 + 1] - bottom[x0] + top[x0];
            int count = (x1 - x0 + 1) * (y1 - y0 + 1);
            float mean = sum / count;
            int value = thresholdPixel(grayRow[x], mean);
            out[x] = 0xff000000 | (value << 16) | (value << 8) | value;
        }
    }
}
