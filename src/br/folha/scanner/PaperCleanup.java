package br.folha.scanner;

import java.util.Arrays;

/** Estimates paper brightness and the lighting color from the light end of local histograms. */
final class PaperCleanup {
    private final int columns;
    private final int rows;
    private final int[] paper;
    /** Papel local SEM o piso de 96 (1.55, F4): só a etapa de ajuste o usa como pivô. */
    private final int[] paperRaw;
    private final float[] redGain, greenGain, blueGain;

    PaperCleanup(int[] sample, int width, int height) {
        int cellSide = Math.max(12, Math.min(width, height) / 20);
        columns = Math.max(1, Math.round(width / (float) cellSide));
        rows = Math.max(1, Math.round(height / (float) cellSide));
        int cells = columns * rows;
        paper = new int[cells];
        paperRaw = new int[cells];
        redGain = new float[cells];
        greenGain = new float[cells];
        blueGain = new float[cells];
        float[] redSamples = new float[cells], greenSamples = new float[cells], blueSamples = new float[cells];
        int reliable = 0;
        int[] histogram = new int[256];
        for (int row = 0; row < rows; row++) {
            int top = row * height / rows, bottom = (row + 1) * height / rows;
            for (int column = 0; column < columns; column++) {
                int left = column * width / columns, right = (column + 1) * width / columns;
                Arrays.fill(histogram, 0);
                for (int y = top; y < bottom; y++) {
                    for (int x = left; x < right; x++) {
                        histogram[luminance(sample[y * width + x])]++;
                    }
                }
                // Read the 82nd percentile so shadows with text still sample the paper.
                int brightCount = Math.max(1, (right - left) * (bottom - top) * 18 / 100);
                int level = 255;
                while (level > 0 && (brightCount -= histogram[level]) > 0) level--;
                int cell = row * columns + column;
                paperRaw[cell] = level;
                paper[cell] = Math.max(96, level);
                int sumRed = 0, sumGreen = 0, sumBlue = 0, accepted = 0;
                for (int y = top; y < bottom; y++) {
                    for (int x = left; x < right; x++) {
                        int pixel = sample[y * width + x];
                        int brightness = luminance(pixel);
                        if (brightness < Math.max(72, level - 10) || brightness > level + 14) continue;
                        int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
                        if (chroma(r, g, b) > 100) continue;
                        sumRed += r;
                        sumGreen += g;
                        sumBlue += b;
                        accepted++;
                    }
                }
                if (accepted < Math.max(1, (right - left) * (bottom - top) / 7)) continue;
                float light = (77 * sumRed + 150 * sumGreen + 29 * sumBlue) / 256f;
                redSamples[reliable] = redGain[cell] = boundedGain(light, sumRed);
                greenSamples[reliable] = greenGain[cell] = boundedGain(light, sumGreen);
                blueSamples[reliable] = blueGain[cell] = boundedGain(light, sumBlue);
                reliable++;
            }
        }
        float sharedRed = median(redSamples, reliable);
        float sharedGreen = median(greenSamples, reliable);
        float sharedBlue = median(blueSamples, reliable);
        for (int cell = 0; cell < cells; cell++) {
            // Neighboring paper can be lit differently. A strongly divergent cell
            // is more likely to contain a graphic than a reference for white.
            boolean useLocal = redGain[cell] != 0 && Math.abs(redGain[cell] - sharedRed) < .22f
                    && Math.abs(greenGain[cell] - sharedGreen) < .22f
                    && Math.abs(blueGain[cell] - sharedBlue) < .22f;
            redGain[cell] = useLocal ? mix(sharedRed, redGain[cell], .8f) : sharedRed;
            greenGain[cell] = useLocal ? mix(sharedGreen, greenGain[cell], .8f) : sharedGreen;
            blueGain[cell] = useLocal ? mix(sharedBlue, blueGain[cell], .8f) : sharedBlue;
        }
    }

    /**
     * Papel local SEM o piso de 96 (1.55, F4): o piso existe para limitar o
     * ganho da limpeza em sombra profunda, mas como pivô de contraste ele
     * mente — no filtro Invertido o papel real fica em ~15 e o pivô 96
     * movia o papel junto com a tinta ao mexer no Contraste. A etapa de
     * ajuste (e o pivô do Realce avançado) usa o nível real do papel da
     * imagem já filtrada; em célula normal é igual ao valor com piso.
     */
    int rawBackground(int x, int y, int width, int height) {
        float gridY = gridPosition(y, height, rows);
        int top = (int) gridY, bottom = Math.min(top + 1, rows - 1);
        float vertical = gridY - top;
        float gridX = gridPosition(x, width, columns);
        int left = (int) gridX, right = Math.min(left + 1, columns - 1);
        float horizontal = gridX - left;
        int upper = top * columns, lower = bottom * columns;
        return Math.round(mix(mix(paperRaw[upper + left], paperRaw[upper + right], horizontal),
                mix(paperRaw[lower + left], paperRaw[lower + right], horizontal), vertical));
    }

    void applyRow(int[] pixels, int y, int height) {
        applyRow(pixels, y, height, false);
    }

    void applyRow(int[] pixels, int y, int height, boolean gentle) {
        // Interpolate between cell centers to avoid visible boundaries in the filter.
        float gridY = gridPosition(y, height, rows);
        int top = (int) gridY, bottom = Math.min(top + 1, rows - 1);
        float vertical = gridY - top;
        int width = pixels.length;
        for (int x = 0; x < width; x++) {
            float gridX = gridPosition(x, width, columns);
            int left = (int) gridX, right = Math.min(left + 1, columns - 1);
            float horizontal = gridX - left;
            int upper = top * columns, lower = bottom * columns;
            int background = Math.round(mix(mix(paper[upper + left], paper[upper + right], horizontal),
                    mix(paper[lower + left], paper[lower + right], horizontal), vertical));
            int pixel = pixels[x];
            int red = balance((pixel >>> 16) & 255, redGain, upper, lower, left, right, horizontal, vertical);
            int green = balance((pixel >>> 8) & 255, greenGain, upper, lower, left, right, horizontal, vertical);
            int blue = balance(pixel & 255, blueGain, upper, lower, left, right, horizontal, vertical);
            int value = brightness(red, green, blue);
            int chroma = chroma(red, green, blue);
            int neutralTone = Math.max(0, 255 - 3 * Math.max(0, background - value - 2));

            // Keep the strong cleanup for neutral ink and paper. Saturated ink
            // receives a gentler exposure lift, keeping highlighters bright.
            float colorWeight = Math.min(1f, Math.max(0f, (chroma - 8) / 32f));
            int colorTone = Math.round(value + Math.min((255 - background) * .55f, (255 - value) * .18f));
            int corrected = Math.round(mix(neutralTone, colorTone, colorWeight));
            if (gentle) {
                // Lift the estimated paper while retaining contrast in faint ink and color marks.
                float exposure = Math.max(0, 245 - background);
                float relative = value / (float)Math.max(1, background);
                float preserveInk = Math.min(1f, Math.max(0f, (relative - .38f) / .62f));
                corrected = Math.min(255, value + Math.round(exposure * preserveInk * (1 - .52f * colorWeight)));
            }
            red = tone(red, value, corrected);
            green = tone(green, value, corrected);
            blue = tone(blue, value, corrected);
            pixels[x] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    /**
     * Parâmetros do Realce avançado (1.52), implementação própria do
     * LagoScanner inspirada no Magic Pro do CamScanner 7.29.6 (índice 7 da
     * interface, "super filter", modo -12 do motor). Os valores são o ponto
     * de partida da especificação — não foram copiados do CamScanner — e
     * ficam em constantes nomeadas para o usuário calibrar depois.
     *
     * Mapeamento dos ajustes do painel (Brilho / Contraste / Detalhe, 0–100,
     * 50 = neutro em todos):
     * <ul>
     * <li>Brilho: deslocamento de luminância {@code shift = (brightness - 50)
     * × ADVANCED_BRIGHTNESS_PER_STEP} níveis; 0 escurece 60 níveis, 100
     * clareia 60. Aplicado depois do contraste, sobre a luminância já
     * corrigida, com amortecimento em pixels saturados.</li>
     * <li>Contraste: ganho em torno do fundo local {@code gain = 1 +
     * (contrast - 50) / 100 × ADVANCED_CONTRAST_RANGE}; 0 achata (ganho
     * 0,7), 100 endurece (ganho 1,3). O ganho extra é amortecido em
     * pixels saturados, para a cor não endurecer junto.</li>
     * <li>Detalhe: intensidade da nitidez {@code strength =
     * ADVANCED_SHARPEN_STRENGTH × detail / 50}; 0 = sem nitidez extra,
     * 50 = intensidade base 0,25, 100 = 0,5 (o dobro da base, sempre
     * limitado a ±ADVANCED_SHARPEN_LIMIT níveis por pixel).</li>
     * </ul>
     * 50/50/50 = só o processamento base: correção de sombra suave +
     * contraste neutro + nitidez base. A nitidez usa raio ~1 px na
     * referência de {@link #ADVANCED_SHARPEN_REFERENCE} px, escalado com a
     * resolução de renderização (ver {@link #advancedSharpenRadius}).
     */
    static final float ADVANCED_SHARPEN_STRENGTH = 0.25f;
    static final int ADVANCED_SHARPEN_LIMIT = 8;
    /** Referência da escala do raio de nitidez (1.55, F5): 480 px (era 1600). */
    static final int ADVANCED_SHARPEN_REFERENCE = 480;
    static final float ADVANCED_BRIGHTNESS_PER_STEP = 1.2f;
    static final float ADVANCED_CONTRAST_RANGE = 0.6f;
    /** Amortecimento do tratamento em pixels saturados (0 = sem, 1 = total). */
    static final float ADVANCED_COLOR_DAMP = 0.5f;

    /** Deslocamento de luminância do Brilho: (brightness - 50) × 1,2 níveis. */
    static float advancedBrightnessShift(int brightness) {
        return (brightness - 50) * ADVANCED_BRIGHTNESS_PER_STEP;
    }

    /** Ganho de contraste em torno do fundo local: 1 + (contrast - 50) / 100 × 0,6. */
    static float advancedContrastGain(int contrast) {
        return 1f + (contrast - 50) / 100f * ADVANCED_CONTRAST_RANGE;
    }

    /** Intensidade da nitidez: 0,25 × detail / 50 (0 = sem nitidez extra). */
    static float advancedSharpenStrength(int detail) {
        return detail <= 0 ? 0f : ADVANCED_SHARPEN_STRENGTH * (detail / 50f);
    }

    /**
     * Raio da nitidez em pixels: ~1 px na referência de 480 px, escalado
     * com o lado maior renderizado (480 px -> 1, 1350 px -> 3, 3200 px -> 7,
     * 4800 px -> 10). A escala é proporcional (1.55, F5): antes, a
     * referência era 1600 px com teto de 3 — a prévia (480 px, raio 1)
     * realçava traços de 1–2 px e a exportação (4800 px, raio 3) não
     * alcançava os mesmos traços com 10–20 px, uma diferença relativa de
     * ~30–45% entre o que o usuário via e o que o PDF trazia. O raio
     * precisa passar da metade da largura do traço em pixels para realçá-lo;
     * como o traço cresce com a resolução, o raio tem que crescer junto.
     * O teto de 12 px só limita tamanhos absurdos (acima de ~5700 px); o
     * limite de exportação é 4800 px, então nunca prende na prática.
     */
    static int advancedSharpenRadius(int longestSide) {
        return Math.max(1, Math.min(12, Math.round(longestSide / (float) ADVANCED_SHARPEN_REFERENCE)));
    }

    /**
     * Aplica o Realce avançado a uma linha, sem nitidez (a nitidez vive em
     * {@link #applyAdvancedSharpen}, que precisa das linhas vizinhas).
     *
     * O processamento parte da foto original com a geometria salva: NÃO há
     * Papel limpo nem Preto e branco antes — só a correção abaixo, sobre a
     * luminância balanceada pelos ganhos por canal já existentes.
     * <ol>
     * <li>Correção de sombra suave: a mesma fórmula do ramo gentle de
     * {@link #applyRow(int[], int, int, boolean)} — clarear com base no
     * fundo local (alvo 245) e limitar o ganho em sombras muito escuras
     * (preserveInk zera o ganho na tinta escura). Duplicada aqui de
     * propósito para applyRow não mudar.</li>
     * <li>Contraste moderado em torno do fundo local (fórmula em
     * {@link #advancedContrastGain}); o ganho extra é amortecido em
     * pixels saturados ({@link #ADVANCED_COLOR_DAMP}).</li>
     * <li>Brilho: deslocamento de luminância
     * ({@link #advancedBrightnessShift}), também amortecido em pixels
     * saturados. Não há recorte dos tons claros além do clamp em 255.</li>
     * </ol>
     * A neutralização de cor é moderada: os canais passam pelo
     * balanceamento local (gains) e o peso gradual colorWeight reduz a
     * força do tratamento em pixels saturados — assinatura azul, carimbo
     * vermelho, marca-texto amarelo e fotografia continuam reconhecíveis.
     */
    void applyAdvancedRow(int[] pixels, int y, int height, int brightness, int contrast) {
        // Interpolate between cell centers to avoid visible boundaries in the filter.
        float gridY = gridPosition(y, height, rows);
        int top = (int) gridY, bottom = Math.min(top + 1, rows - 1);
        float vertical = gridY - top;
        int width = pixels.length;
        float contrastGain = advancedContrastGain(contrast);
        float brightnessShift = advancedBrightnessShift(brightness);
        for (int x = 0; x < width; x++) {
            float gridX = gridPosition(x, width, columns);
            int left = (int) gridX, right = Math.min(left + 1, columns - 1);
            float horizontal = gridX - left;
            int upper = top * columns, lower = bottom * columns;
            int background = Math.round(mix(mix(paper[upper + left], paper[upper + right], horizontal),
                    mix(paper[lower + left], paper[lower + right], horizontal), vertical));
            int pixel = pixels[x];
            int red = balance((pixel >>> 16) & 255, redGain, upper, lower, left, right, horizontal, vertical);
            int green = balance((pixel >>> 8) & 255, greenGain, upper, lower, left, right, horizontal, vertical);
            int blue = balance(pixel & 255, blueGain, upper, lower, left, right, horizontal, vertical);
            int value = brightness(red, green, blue);
            int chroma = chroma(red, green, blue);
            // Peso gradual: 0 em pixel neutro, 1 em pixel bem saturado.
            float colorWeight = Math.min(1f, Math.max(0f, (chroma - 8) / 32f));
            // 1. Sombra suave (mesma fórmula do ramo gentle de applyRow).
            float exposure = Math.max(0, 245 - background);
            float relative = value / (float) Math.max(1, background);
            float preserveInk = Math.min(1f, Math.max(0f, (relative - .38f) / .62f));
            float corrected = Math.min(255, value + exposure * preserveInk * (1 - .52f * colorWeight));
            // 2–3. Contraste em torno do fundo local + Brilho (ver
            // adjustTone): a mesma matemática da etapa de ajuste
            // compartilhada da 1.53, na mesma passada para o Realce
            // avançado não arredondar a linha duas vezes. O pivô é o
            // papel DEPOIS do filtro (1.55, F2): o valor que um pixel de
            // papel teria após a correção de sombra — calculado com a
            // mesma fórmula da correção, avaliada no nível real do papel
            // (rawBackground). Em célula normal dá 245 (o alvo da
            // correção); em sombra profunda dá o papel corrigido real
            // (~119), não 245. A etapa compartilhada pivota no papel da
            // imagem já filtrada (~255 no Papel limpo); antes, o Realce
            // avançado pivotava no fundo ORIGINAL (~235), então o mesmo
            // Contraste movia o papel e escurecia a tinta de forma
            // diferente por filtro.
            float targetExposure = Math.max(0, 245 - background);
            int raw = rawBackground(x, y, width, height);
            float targetRelative = raw / (float) Math.max(1, background);
            float targetPreserve = Math.min(1f, Math.max(0f, (targetRelative - .38f) / .62f));
            int paperTarget = Math.min(255, Math.round(raw + targetExposure * targetPreserve));
            corrected = adjustTone(corrected, paperTarget, colorWeight, contrastGain, brightnessShift);
            int out = Math.round(corrected);
            red = tone(red, value, out);
            green = tone(green, value, out);
            blue = tone(blue, value, out);
            pixels[x] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    /**
     * Contraste em torno do fundo local + Brilho (passos 2–3 do Realce
     * avançado, 1.52), numa só função para a etapa de ajuste
     * compartilhada da 1.53 usar a mesma matemática: o ganho extra de
     * contraste e o deslocamento de brilho são amortecidos em pixels
     * saturados ({@link #ADVANCED_COLOR_DAMP}), para a cor não endurecer
     * junto. Com ganho 1 e deslocamento 0 devolve {@code corrected} sem
     * mudar — é o que faz a etapa de ajuste ser um no-op com 50/50.
     * {@code contrastGain} e {@code brightnessShift} vêm de
     * {@link #advancedContrastGain} e {@link #advancedBrightnessShift},
     * calculados uma vez por linha pelo chamador.
     */
    static float adjustTone(float corrected, int background, float colorWeight,
                            float contrastGain, float brightnessShift) {
        float damp = 1f - ADVANCED_COLOR_DAMP * colorWeight;
        float value = background + (corrected - background) * (1f + (contrastGain - 1f) * damp);
        return Math.max(0, Math.min(255, value + brightnessShift * damp));
    }

    /**
     * Etapa de ajuste pós-filtro compartilhada (1.53): Brilho e Contraste
     * sobre a linha já filtrada, com os mesmos mapeamentos da 1.52 (ver
     * {@link #adjustTone}). A linha já chega filtrada — não há correção
     * de sombra nem balanceamento de canais aqui — e a nitidez vive em
     * {@link #applySharpen}, que precisa das linhas vizinhas. Com
     * 50/50 o ganho é 1 e o deslocamento é 0, então cada pixel sai
     * idêntico ao que entrou (o {@code tone} com saída igual à entrada
     * devolve o canal sem mudar).
     */
    void applyAdjustRow(int[] pixels, int y, int height, int brightness, int contrast) {
        int width = pixels.length;
        float contrastGain = advancedContrastGain(contrast);
        float brightnessShift = advancedBrightnessShift(brightness);
        for (int x = 0; x < width; x++) {
            // Pivô do contraste (1.55, F4): o papel real da imagem já
            // filtrada, sem o piso de 96 — ver rawBackground. Em célula
            // normal é o mesmo valor de antes; no Invertido (papel ~15)
            // e em sombra profunda, o Contraste não move mais o papel.
            int background = rawBackground(x, y, width, height);
            int pixel = pixels[x];
            int red = (pixel >>> 16) & 255, green = (pixel >>> 8) & 255, blue = pixel & 255;
            int value = brightness(red, green, blue);
            int chroma = chroma(red, green, blue);
            float colorWeight = Math.min(1f, Math.max(0f, (chroma - 8) / 32f));
            int out = Math.round(adjustTone(value, background, colorWeight, contrastGain, brightnessShift));
            red = tone(red, value, out);
            green = tone(green, value, out);
            blue = tone(blue, value, out);
            pixels[x] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    /**
     * Intensidade da nitidez da etapa de ajuste (1.53): a base do filtro
     * mais 0,25 × (detail − 50)/50, nunca negativa. A base é
     * {@link #ADVANCED_SHARPEN_STRENGTH} no Realce avançado e 0 nos
     * outros filtros — por isso 50/50/50 é neutro para os outros filtros
     * (sem nitidez extra) e é a nitidez base do Realce avançado; com
     * detail = 0 não há nitidez extra; com 100, o dobro da base. Com a
     * base do Realce avançado, o resultado é o mesmo de
     * {@link #advancedSharpenStrength}: 0,25 × detail/50.
     */
    static float adjustSharpenStrength(int detail, float baseSharpen) {
        return Math.max(0f, baseSharpen + ADVANCED_SHARPEN_STRENGTH * (detail - 50) / 50f);
    }

    /**
     * Nitidez do Realce avançado (unsharp mask de luminância) sobre uma
     * linha já processada por {@link #applyAdvancedRow}. {@code prevLuma},
     * {@code curLuma} e {@code nextLuma} são as luminâncias das linhas
     * vizinhas já processadas (nas bordas da página o chamador passa a
     * própria linha como vizinha ausente); {@code radius} vem de
     * {@link #advancedSharpenRadius}. O desfoque é a média em cruz dos 4
     * vizinhos (acima, abaixo, esquerda e direita a {@code radius} px); o
     * sinal é {@code centro - desfoque} e o delta é limitado a
     * ±{@link #ADVANCED_SHARPEN_LIMIT} níveis, então não há contorno duplo
     * nem recorte dos tons claros — um traço fino de 1 px é realçado, não
     * duplicado. O delta também é amortecido em pixels saturados. Com
     * {@code detail <= 0} a intensidade é zero e a linha não muda.
     */
    void applyAdvancedSharpen(int[] pixels, int[] prevLuma, int[] curLuma, int[] nextLuma,
                              int detail, int radius) {
        applySharpen(pixels, prevLuma, curLuma, nextLuma, advancedSharpenStrength(detail), radius);
    }

    /**
     * Como {@link #applyAdvancedSharpen}, com a intensidade explícita —
     * a nitidez da etapa de ajuste compartilhada da 1.53. Com
     * {@code strength == 0} a linha não muda.
     */
    void applySharpen(int[] pixels, int[] prevLuma, int[] curLuma, int[] nextLuma,
                      float strength, int radius) {
        if (strength == 0f) return;
        int width = pixels.length;
        for (int x = 0; x < width; x++) {
            int left = curLuma[Math.max(0, x - radius)];
            int right = curLuma[Math.min(width - 1, x + radius)];
            int blur = (prevLuma[x] + nextLuma[x] + left + right + 2) / 4;
            int signal = curLuma[x] - blur;
            if (signal == 0) continue;
            int pixel = pixels[x];
            int red = (pixel >>> 16) & 255, green = (pixel >>> 8) & 255, blue = pixel & 255;
            int value = brightness(red, green, blue);
            int chroma = chroma(red, green, blue);
            float colorWeight = Math.min(1f, Math.max(0f, (chroma - 8) / 32f));
            int delta = Math.round(strength * (1f - ADVANCED_COLOR_DAMP * colorWeight) * signal);
            delta = Math.max(-ADVANCED_SHARPEN_LIMIT, Math.min(ADVANCED_SHARPEN_LIMIT, delta));
            if (delta == 0) continue;
            int corrected = Math.max(0, Math.min(255, value + delta));
            red = tone(red, value, corrected);
            green = tone(green, value, corrected);
            blue = tone(blue, value, corrected);
            pixels[x] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    /**
     * Ganho de saturação do Colorido (1.51): parâmetro ajustável do filtro.
     * Aplica-se sobre o pixel já limpo: canal = luma + (canal - luma) ×
     * SATURATION_GAIN, com clamp em 0–255. Cinza, branco e preto têm desvio
     * zero em relação à luminância e não mudam; só a cor ganha força. A
     * luminância é preservada pela matemática do ganho (a média ponderada
     * dos canais não muda) — só arredondamento e o clamp em 0/255, quando
     * um canal estoura, podem deslocá-la em poucos níveis.
     */
    static final float SATURATION_GAIN = 1.5f;

    /**
     * Aplica Colorido: a mesma limpeza de papel de {@link #applyRow} no modo
     * não-gentle (balanceamento por ganhos locais + correção tonal
     * neutralTone/colorTone/tone — o mesmo caminho do Papel limpo, sem
     * mudar o comportamento dele) e, sobre o pixel já limpo, o ganho de
     * saturação {@link #SATURATION_GAIN}. O modo de cor do CamScanner é o
     * "magic" (interno 2), mas os smali dele não contêm nenhum parâmetro
     * numérico identificável — o fator 1,5 é o padrão escolhido aqui.
     */
    void applyColorRow(int[] pixels, int y, int height) {
        // Interpolate between cell centers to avoid visible boundaries in the filter.
        float gridY = gridPosition(y, height, rows);
        int top = (int) gridY, bottom = Math.min(top + 1, rows - 1);
        float vertical = gridY - top;
        int width = pixels.length;
        for (int x = 0; x < width; x++) {
            float gridX = gridPosition(x, width, columns);
            int left = (int) gridX, right = Math.min(left + 1, columns - 1);
            float horizontal = gridX - left;
            int upper = top * columns, lower = bottom * columns;
            int background = Math.round(mix(mix(paper[upper + left], paper[upper + right], horizontal),
                    mix(paper[lower + left], paper[lower + right], horizontal), vertical));
            int pixel = pixels[x];
            int red = balance((pixel >>> 16) & 255, redGain, upper, lower, left, right, horizontal, vertical);
            int green = balance((pixel >>> 8) & 255, greenGain, upper, lower, left, right, horizontal, vertical);
            int blue = balance(pixel & 255, blueGain, upper, lower, left, right, horizontal, vertical);
            int value = brightness(red, green, blue);
            int chroma = chroma(red, green, blue);
            int neutralTone = Math.max(0, 255 - 3 * Math.max(0, background - value - 2));

            // Keep the strong cleanup for neutral ink and paper. Saturated ink
            // receives a gentler exposure lift, keeping highlighters bright.
            float colorWeight = Math.min(1f, Math.max(0f, (chroma - 8) / 32f));
            int colorTone = Math.round(value + Math.min((255 - background) * .55f, (255 - value) * .18f));
            int corrected = Math.round(mix(neutralTone, colorTone, colorWeight));
            red = tone(red, value, corrected);
            green = tone(green, value, corrected);
            blue = tone(blue, value, corrected);
            // Ganho de saturação sobre o pixel já limpo, em torno da
            // luminância dele: cinza/branco/preto (desvio 0) não mudam.
            int luma = brightness(red, green, blue);
            red = saturate(red, luma);
            green = saturate(green, luma);
            blue = saturate(blue, luma);
            pixels[x] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    private static int saturate(int channel, int luma) {
        return Math.max(0, Math.min(255, Math.round(luma + (channel - luma) * SATURATION_GAIN)));
    }

    /**
     * Luminância padrão BT.601 do filtro Cinza (1.56): Y = 0,299·R +
     * 0,587·G + 0,114·B. Implementação própria padrão — a folha grey do
     * CamScanner (caso 3 do switch, sub_123c0) NÃO foi descompilada, então
     * isto não é cópia dela. O app já tinha um "Cinza" (GRAY, matriz de
     * saturação 0 com coeficientes do Android, 0,213/0,715/0,072); o novo
     * filtro se chama "Cinza (luma)" na tira para os dois não terem o
     * mesmo nome. Arredondamento para o inteiro mais próximo (0,5 soma).
     */
    static int cinzaLuminance(int red, int green, int blue) {
        return (299 * red + 587 * green + 114 * blue + 500) / 1000;
    }

    /** Aplica Cinza (luma): cada pixel vira cinza pela luminância BT.601. */
    void applyCinzaRow(int[] pixels, int y, int height) {
        int width = pixels.length;
        for (int x = 0; x < width; x++) {
            int pixel = pixels[x];
            int out = cinzaLuminance((pixel >>> 16) & 255, (pixel >>> 8) & 255, pixel & 255);
            pixels[x] = 0xff000000 | (out << 16) | (out << 8) | out;
        }
    }

    /**
     * Nitidez (1.56), implementação própria inspirada no sharpEnhance do
     * CamScanner 7.30.5 (scanet::sharpEnhance @ 0x29800, relatório Hopper
     * §3.3): unsharp mask por pixel e por canal com ganho por partes
     * sobre a diferença d = src − ref, onde ref é a imagem desfocada
     * (aqui, box blur 3x3 — o raio do desfoque de referência do
     * CamScanner não foi recuperado; o blur 3x3 é o menor que capta o
     * traço de 1 px, o mesmo raio-base da nitidez do Realce avançado).
     *
     * Ganho por partes (limiares −20 e −10 do nativo):
     * <ul>
     * <li>d &lt; −20 → 2·d (dobra — borda escura forte é ampliada);</li>
     * <li>−20 ≤ d ≤ −10 → d (mantém);</li>
     * <li>d &gt; −10 → d/2 (metade — diferença pequena, provável ruído ou
     * textura de papel, é atenuada).</li>
     * </ul>
     * A divisão por 2 é deslocamento aritmético (igual ao SAR do nativo:
     * −9/2 = −5). Saída: dst = clamp(src + força × ganho, 0, 255).
     *
     * A LUT do CamScanner NÃO foi extraída (está em .rodata, sem
     * decodificação confiável) — aqui a LUT é a identidade com clamp, e
     * isso está documentado em vez de fingido.
     */
    /** Limiares do ganho por partes (do nativo). */
    static final int SHARPEN_DOUBLE_BELOW = -20;
    static final int SHARPEN_HALF_ABOVE = -10;
    /** Patamares de minDim para a escala do nível (400 e 1600 px, do nativo). */
    static final int SHARPEN_MINDIM_FIRST = 400;
    static final int SHARPEN_MINDIM_SECOND = 1600;
    /** Nível base da nitidez (o level do sharpEnhance; 1 = o ganho puro). */
    static final int SHARPEN_BASE_LEVEL = 1;

    /**
     * Deslocamento do nível por minDim (do nativo: shift = 1 se minDim &gt;
     * 400, outro patamar se minDim &gt; 1600): 0 (≤ 400 px), 1 (401–1600)
     * ou 2 (&gt; 1600).
     */
    static int sharpenLevelShift(int minDim) {
        int shift = 0;
        if (minDim > SHARPEN_MINDIM_FIRST) shift++;
        if (minDim > SHARPEN_MINDIM_SECOND) shift++;
        return shift;
    }

    /**
     * Força da nitidez por minDim: level &lt;&lt; shift, com level base 1 —
     * 1 (≤ 400 px), 2 (401–1600) ou 4 (&gt; 1600). No CamScanner o nível
     * escalado alimenta a construção da LUT (conteúdo não recuperado);
     * aqui ele multiplica o ganho diretamente: foto maior precisa de
     * nitidez mais forte para o mesmo efeito visível, e o clamp em 0–255
     * impede o estouro. É uma interpretação documentada, não o
     * comportamento medido do nativo.
     */
    static int sharpenStrength(int minDim) {
        return SHARPEN_BASE_LEVEL << sharpenLevelShift(minDim);
    }

    /** Ganho por partes da Nitidez sobre d = src − ref. */
    static int sharpenGain(int d) {
        if (d < SHARPEN_DOUBLE_BELOW) return d << 1;
        if (d > SHARPEN_HALF_ABOVE) return d >> 1;
        return d;
    }

    /** Nitidez de um canal: clamp(src + força × ganho(src − ref), 0, 255). */
    static int sharpenChannel(int src, int ref, int strength) {
        return Math.max(0, Math.min(255, src + strength * sharpenGain(src - ref)));
    }

    /**
     * Média 3x3 de um canal sobre as 3 linhas vizinhas (a linha, a de cima
     * e a de baixo), com clamp nas bordas da linha. {@code shift} é 16 (R),
     * 8 (G) ou 0 (B). A média é (soma + 4) / 9 (arredondamento).
     */
    private static int boxBlurChannel(int[] prevRow, int[] curRow, int[] nextRow,
                                      int left, int x, int right, int shift) {
        int sum = ((prevRow[left] >>> shift) & 255) + ((prevRow[x] >>> shift) & 255)
                + ((prevRow[right] >>> shift) & 255)
                + ((curRow[left] >>> shift) & 255) + ((curRow[x] >>> shift) & 255)
                + ((curRow[right] >>> shift) & 255)
                + ((nextRow[left] >>> shift) & 255) + ((nextRow[x] >>> shift) & 255)
                + ((nextRow[right] >>> shift) & 255);
        return (sum + 4) / 9;
    }

    /**
     * Nitidez de uma linha a partir das 3 linhas vizinhas (a linha, a de
     * cima e a de baixo; nas bordas da página o chamador passa a própria
     * linha como vizinha ausente, o mesmo padrão da nitidez do Realce
     * avançado). A referência de cada pixel é o box blur 3x3 por canal;
     * a saída é {@link #sharpenChannel} por canal. Não muda as linhas de
     * entrada; escreve só em {@code out}.
     */
    static void applyNitidezRows(int[] out, int[] prevRow, int[] curRow, int[] nextRow, int strength) {
        int width = curRow.length;
        for (int x = 0; x < width; x++) {
            int left = Math.max(0, x - 1), right = Math.min(width - 1, x + 1);
            int pixel = curRow[x];
            int red = sharpenChannel((pixel >>> 16) & 255,
                    boxBlurChannel(prevRow, curRow, nextRow, left, x, right, 16), strength);
            int green = sharpenChannel((pixel >>> 8) & 255,
                    boxBlurChannel(prevRow, curRow, nextRow, left, x, right, 8), strength);
            int blue = sharpenChannel(pixel & 255,
                    boxBlurChannel(prevRow, curRow, nextRow, left, x, right, 0), strength);
            out[x] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    /**
     * Colorido Adaptativo (1.56), etapa 1: correção adaptativa de
     * iluminação (flat-field local), implementação própria inspirada no
     * padrão de iluminação adaptativa da análise do CamScanner
     * (EvaluationIllumination + filtro min/max local para estimar o
     * fundo/papel). A matemática do enhance_color do CamScanner NÃO foi
     * recuperada (Hopper OOM) — isto não é cópia dele.
     *
     * O fundo local por canal é estimado por um blur de raio grande
     * (miniatura desfocada, ver {@link #boxBlurSmall}): cada pixel é
     * corrigido por canal com corrigido = src × (240 / max(fundo, 60)),
     * com clamp em 255. A referência 240 deixa o papel em ~240 (o Colorido
     * da etapa 2 leva a 255); o piso 60 limita o ganho a 4× e evita a
     * explosão de ruído onde o fundo é tinta escura. A proporção
     * tinta/papel é preservada (a correção é um ganho por canal), então a
     * tinta continua tinta na etapa 2.
     *
     * O fundo é o papel mais claro da vizinhança (ver {@link #maxFilterSmall}),
     * não a média: tinta e manchas coloridas não puxam o fundo para baixo.
     * Sem isso a tinta saía azulada e clara (o fundo estimado caía para
     * (199,148,124) onde o papel era ~210) e o papel ficava desigual.
     */
    /** Referência do flat-field: o papel local vai para 240. */
    static final int FLATFIELD_REFERENCE = 240;
    /** Piso do fundo local: ganho máximo de 240/60 = 4×. */
    static final int FLATFIELD_FLOOR = 60;
    /** Raio mínimo do blur do fundo (px na imagem original). */
    static final int FLATFIELD_MIN_RADIUS = 15;
    /** Divisor da menor dimensão para o raio do blur (raio = max(15, minDim/16)). */
    static final int FLATFIELD_RADIUS_DIVISOR = 16;

    /** Raio do blur do fundo local por minDim (na imagem original). */
    static int flatFieldRadius(int minDim) {
        return Math.max(FLATFIELD_MIN_RADIUS, minDim / FLATFIELD_RADIUS_DIVISOR);
    }

    /** Correção flat-field de um canal: src × (240 / max(fundo, 60)), clamp 255. */
    static int flatFieldCorrect(int src, int background) {
        int bg = Math.max(FLATFIELD_FLOOR, background);
        return Math.min(255, Math.round(src * (FLATFIELD_REFERENCE / (float) bg)));
    }

    /**
     * Filtro de máximo 5×5 (raio 2) na miniatura, por canal: o fundo estimado é o
     * papel mais claro da vizinhança, não a média. Tinta e manchas coloridas não
     * puxam o fundo para baixo — a média as misturaria ao papel e clarearia a
     * tinta na correção (na 1.56, a tinta saía azulada e clara: fundo estimado
     * (199,148,124) onde o papel era ~210). Mesmo padrão min/max de estimativa
     * de fundo da análise do CamScanner (EvaluationIllumination + filtro min/max
     * local); o valor exato do raio é escolha própria. Aplica-se antes do blur,
     * que suaviza o resultado.
     */
    static int[] maxFilterSmall(int[] pixels, int width, int height) {
        int[] out = new int[pixels.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int maxR = 0, maxG = 0, maxB = 0;
                for (int dy = -2; dy <= 2; dy++) {
                    int yy = Math.min(height - 1, Math.max(0, y + dy));
                    for (int dx = -2; dx <= 2; dx++) {
                        int xx = Math.min(width - 1, Math.max(0, x + dx));
                        int p = pixels[yy * width + xx];
                        int r = (p >>> 16) & 255, g = (p >>> 8) & 255, b = p & 255;
                        if (r > maxR) maxR = r;
                        if (g > maxG) maxG = g;
                        if (b > maxB) maxB = b;
                    }
                }
                out[y * width + x] = 0xff000000 | (maxR << 16) | (maxG << 8) | maxB;
            }
        }
        return out;
    }

    /**
     * Box blur raio 2 (5x5) sobre a miniatura do fundo; nas bordas o pixel
     * da borda se repete. A miniatura é pequena (lado menor ~32 px), então
     * o 5x5 direto é barato.
     */
    static int[] boxBlurSmall(int[] pixels, int width, int height) {
        int[] out = new int[pixels.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int red = 0, green = 0, blue = 0, count = 0;
                for (int dy = -2; dy <= 2; dy++) {
                    int yy = Math.max(0, Math.min(height - 1, y + dy));
                    for (int dx = -2; dx <= 2; dx++) {
                        int xx = Math.max(0, Math.min(width - 1, x + dx));
                        int pixel = pixels[yy * width + xx];
                        red += (pixel >>> 16) & 255;
                        green += (pixel >>> 8) & 255;
                        blue += pixel & 255;
                        count++;
                    }
                }
                out[y * width + x] = 0xff000000 | ((red / count) << 16)
                        | ((green / count) << 8) | (blue / count);
            }
        }
        return out;
    }

    /**
     * Amostra bilinear de um canal da miniatura desfocada na posição
     * contínua (u, v). Coordenadas fora da miniatura prendem na borda.
     */
    static int sampleBackgroundChannel(int[] small, int smallWidth, int smallHeight,
                                       float u, float v, int shift) {
        float cu = Math.max(0, Math.min(smallWidth - 1, u));
        float cv = Math.max(0, Math.min(smallHeight - 1, v));
        int x0 = (int) cu, y0 = (int) cv;
        int x1 = Math.min(smallWidth - 1, x0 + 1), y1 = Math.min(smallHeight - 1, y0 + 1);
        float fx = cu - x0, fy = cv - y0;
        int c00 = (small[y0 * smallWidth + x0] >>> shift) & 255;
        int c10 = (small[y0 * smallWidth + x1] >>> shift) & 255;
        int c01 = (small[y1 * smallWidth + x0] >>> shift) & 255;
        int c11 = (small[y1 * smallWidth + x1] >>> shift) & 255;
        return Math.round((c00 * (1 - fx) + c10 * fx) * (1 - fy)
                + (c01 * (1 - fx) + c11 * fx) * fy);
    }

    /**
     * Correção flat-field de uma linha, amostrando o fundo desfocado em
     * miniatura (bilinear) por canal. {@code small} é a miniatura já
     * desfocada por {@link #boxBlurSmall}; a posição amostrada é o centro
     * do pixel mapeado para a miniatura.
     */
    static void applyFlatFieldRow(int[] row, int y, int width, int height,
                                  int[] small, int smallWidth, int smallHeight) {
        for (int x = 0; x < width; x++) {
            float u = (x + 0.5f) * smallWidth / width - 0.5f;
            float v = (y + 0.5f) * smallHeight / height - 0.5f;
            int pixel = row[x];
            int red = flatFieldCorrect((pixel >>> 16) & 255,
                    sampleBackgroundChannel(small, smallWidth, smallHeight, u, v, 16));
            int green = flatFieldCorrect((pixel >>> 8) & 255,
                    sampleBackgroundChannel(small, smallWidth, smallHeight, u, v, 8));
            int blue = flatFieldCorrect(pixel & 255,
                    sampleBackgroundChannel(small, smallWidth, smallHeight, u, v, 0));
            row[x] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }

    /**
     * Redução por média de área (só para os testes em JVM do Colorido
     * Adaptativo; no aparelho o downscale é o createScaledBitmap
     * bilinear, nativo e sem copiar a página inteira). Reduz
     * width×height para sw×sh, cada pixel da miniatura é a média dos
     * pixels da sua célula.
     */
    static int[] downscaleAverage(int[] pixels, int width, int height, int sw, int sh) {
        int[] out = new int[sw * sh];
        for (int y = 0; y < sh; y++) {
            int top = y * height / sh, bottom = (y + 1) * height / sh;
            for (int x = 0; x < sw; x++) {
                int left = x * width / sw, right = (x + 1) * width / sw;
                long red = 0, green = 0, blue = 0;
                int count = 0;
                for (int yy = top; yy < bottom; yy++) {
                    for (int xx = left; xx < right; xx++) {
                        int pixel = pixels[yy * width + xx];
                        red += (pixel >>> 16) & 255;
                        green += (pixel >>> 8) & 255;
                        blue += pixel & 255;
                        count++;
                    }
                }
                if (count == 0) count = 1;
                out[y * sw + x] = 0xff000000 | ((int) (red / count) << 16)
                        | ((int) (green / count) << 8) | (int) (blue / count);
            }
        }
        return out;
    }

    /** Aplica Preto e branco usando o brilho local do papel, sem serrilhado e sem estourar memória. */
    void applyBlackWhiteRow(int[] pixels, int y, int height) {
        float gridY = gridPosition(y, height, rows);
        int top = (int) gridY, bottom = Math.min(top + 1, rows - 1);
        float vertical = gridY - top;
        int width = pixels.length;
        for (int x = 0; x < width; x++) {
            float gridX = gridPosition(x, width, columns);
            int left = (int) gridX, right = Math.min(left + 1, columns - 1);
            float horizontal = gridX - left;
            int upper = top * columns, lower = bottom * columns;
            int background = Math.round(mix(mix(paper[upper + left], paper[upper + right], horizontal),
                    mix(paper[lower + left], paper[lower + right], horizontal), vertical));
            int pixel = pixels[x];
            int red = balance((pixel >>> 16) & 255, redGain, upper, lower, left, right, horizontal, vertical);
            int green = balance((pixel >>> 8) & 255, greenGain, upper, lower, left, right, horizontal, vertical);
            int blue = balance(pixel & 255, blueGain, upper, lower, left, right, horizontal, vertical);
            int value = brightness(red, green, blue);
            int chroma = chroma(red, green, blue);
            // Queda de brilho em relação ao papel local. Cor forte conta como
            // tinta mesmo com brilho alto: sem isso, marca-texto amarelo e
            // carimbo claro sumiam (luminância perto da do papel, croma alto).
            float drop = background - value + Math.max(0f, chroma - 48) * .25f;
            float whiteCut = Math.max(10f, background * .05f);
            float blackCut = Math.max(28f, background * .20f);
            int out;
            if (drop <= whiteCut) {
                out = 255;
            } else if (drop >= blackCut) {
                out = 0;
            } else {
                float t = (drop - whiteCut) / (blackCut - whiteCut);
                t = t * t * (3f - 2f * t);
                out = Math.round(255f * (1f - t));
            }
            pixels[x] = 0xff000000 | (out << 16) | (out << 8) | out;
        }
    }

    /**
     * Curva tonal do PB Documento (1.50), aplicada sobre a luminância já
     * normalizada pelo fundo local (ver {@link #applyPbDocumentRow}).
     *
     * Limites 150/240 e expoente 1/1,2 da etapa tonal do modo BLACKWHITE
     * (0x13) do CamScanner 7.29.6, conforme pedido do usuário; a
     * normalização de iluminação é implementação própria do LagoScanner
     * (estimativa de fundo do PaperCleanup) — não é uma reprodução do
     * CamScanner. A LUT é calculada uma única vez: tom <= 150 vira 0,
     * tom >= 240 vira 255, e no meio saída = arredondar(255 ×
     * ((tom - 150) / 90)^(1/1,2)), igual em R, G e B.
     */
    private static final int[] PB_DOCUMENT_LUT = buildPbDocumentLut();

    private static int[] buildPbDocumentLut() {
        int[] lut = new int[256];
        for (int tone = 0; tone < 256; tone++) {
            if (tone <= 150) lut[tone] = 0;
            else if (tone >= 240) lut[tone] = 255;
            else lut[tone] = (int) Math.round(255 * Math.pow((tone - 150) / 90.0, 1 / 1.2));
        }
        return lut;
    }

    /** Curva tonal do PB Documento para um tom normalizado de 0 a 255. */
    static int pbDocumentCurve(int tone) {
        return PB_DOCUMENT_LUT[Math.max(0, Math.min(255, tone))];
    }

    /**
     * Aplica PB Documento: normaliza a iluminação pelo fundo local e passa
     * a curva tonal (ver {@link #pbDocumentCurve}). A normalização é
     * flat-field sobre a luminância balanceada: tom = 255 × valor /
     * fundoLocal, limitado a 0–255. O papel (valor ≈ fundoLocal) cai em
     * ~255 e vira branco em qualquer iluminação; a tinta, bem mais escura
     * que o papel local, cai abaixo de 150 e vira preta. O fundoLocal é o
     * mesmo paper[] (percentil 82, mínimo 96) e a mesma interpolação
     * bilinear de applyBlackWhiteRow, então o ganho máximo é 255/96 ≈ 2,7 —
     * não há amplificação ilimitada de ruído em sombra profunda. Não há
     * termo de croma aqui: a saída é cinza por definição (a curva vale
     * igual em R, G e B), então marca-texto claro de luminância alta
     * clareia junto com o papel — comportamento medido no PbDocumentTest,
     * não um defeito da curva. NÃO é chamado pelos filtros existentes.
     */
    void applyPbDocumentRow(int[] pixels, int y, int height) {
        float gridY = gridPosition(y, height, rows);
        int top = (int) gridY, bottom = Math.min(top + 1, rows - 1);
        float vertical = gridY - top;
        int width = pixels.length;
        for (int x = 0; x < width; x++) {
            float gridX = gridPosition(x, width, columns);
            int left = (int) gridX, right = Math.min(left + 1, columns - 1);
            float horizontal = gridX - left;
            int upper = top * columns, lower = bottom * columns;
            int background = Math.round(mix(mix(paper[upper + left], paper[upper + right], horizontal),
                    mix(paper[lower + left], paper[lower + right], horizontal), vertical));
            int pixel = pixels[x];
            int red = balance((pixel >>> 16) & 255, redGain, upper, lower, left, right, horizontal, vertical);
            int green = balance((pixel >>> 8) & 255, greenGain, upper, lower, left, right, horizontal, vertical);
            int blue = balance(pixel & 255, blueGain, upper, lower, left, right, horizontal, vertical);
            int value = brightness(red, green, blue);
            int tone = Math.min(255, Math.round(255f * value / Math.max(1, background)));
            int out = PB_DOCUMENT_LUT[tone];
            pixels[x] = 0xff000000 | (out << 16) | (out << 8) | out;
        }
    }

    private static float boundedGain(float light, int channel) {
        return Math.max(.68f, Math.min(1.55f, light / Math.max(1, channel)));
    }

    private static float median(float[] values, int count) {
        if (count == 0) return 1f;
        Arrays.sort(values, 0, count);
        return (values[(count - 1) / 2] + values[count / 2]) / 2;
    }

    private static int balance(int channel, float[] gains, int upper, int lower, int left, int right,
                               float horizontal, float vertical) {
        float gain = mix(mix(gains[upper + left], gains[upper + right], horizontal),
                mix(gains[lower + left], gains[lower + right], horizontal), vertical);
        return Math.min(255, Math.round(channel * gain));
    }

    private static int chroma(int red, int green, int blue) {
        return Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue));
    }

    private static int tone(int channel, int value, int corrected) {
        if (corrected == value) return channel;
        if (corrected < value) return (channel * corrected + value / 2) / value;
        int headroom = 255 - value;
        return 255 - ((255 - channel) * (255 - corrected) + headroom / 2) / headroom;
    }

    private static float gridPosition(int position, int extent, int cells) {
        return Math.max(0, Math.min(cells - 1, (position + .5f) * cells / extent - .5f));
    }

    private static float mix(float first, float second, float fraction) {
        return first + (second - first) * fraction;
    }

    static int luminance(int pixel) {
        return brightness((pixel >>> 16) & 255, (pixel >>> 8) & 255, pixel & 255);
    }

    private static int brightness(int red, int green, int blue) {
        return (77 * red + 150 * green + 29 * blue) >> 8;
    }
}
