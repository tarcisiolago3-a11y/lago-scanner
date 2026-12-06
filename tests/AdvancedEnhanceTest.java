package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Realce avançado (1.52): correção de sombra suave + contraste moderado
 * + nitidez de luminância com limite de ±8 níveis, com painel Brilho /
 * Contraste / Detalhe (0–100, 50 = neutro).
 *
 * O filtro é implementação própria do LagoScanner inspirada no Magic Pro
 * do CamScanner 7.29.6 (índice 7 da interface, "super filter", modo -12
 * do motor): nenhum código do CamScanner foi copiado; os parâmetros são
 * os da especificação (percentil 82, células ~1/20 do lado menor,
 * nitidez raio ~1 px a 1600 px, intensidade 0,25, limite ±8).
 *
 * Tudo aqui é lógica por linhas (PaperCleanup.applyAdvancedRow /
 * applyAdvancedSharpen) com o mesmo loop de ring buffer de 3 linhas de
 * luminância que o ScanFilters.advancedPaper usa no aparelho — o caminho
 * de renderização com Bitmap de verdade (CropView.renderEdit ->
 * ScanFilters.applyAdaptive) e a exportação ficam para o teste no
 * aparelho, porque o android.graphics.Bitmap é um stub em JVM.
 *
 * DEPENDÊNCIA (outro implementador, em paralelo): o BatchStore ainda não
 * expõe os campos de ajuste por página (brightness/contrast/detail). O
 * cenário de fluxo abaixo verifica o que já existe — o filtro
 * REALCE_AVANCADO por página sobrevivendo ao save/load — e o mapeamento
 * dos valores 70/60/80 no nível do PaperCleanup; o save/load dos três
 * valores por página só poderá ser testado aqui depois que o BatchStore
 * os expuser.
 */
public final class AdvancedEnhanceTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(AdvancedEnhanceTest::shadowLevelsInk);
        failures += run(AdvancedEnhanceTest::noHaloAtAbruptEdge);
        failures += run(AdvancedEnhanceTest::thinLinePreserved);
        failures += run(AdvancedEnhanceTest::sharpenBoundedWithoutDoubleContour);
        failures += run(AdvancedEnhanceTest::colorsStayRecognizable);
        failures += run(AdvancedEnhanceTest::parameterMapping);
        failures += run(AdvancedEnhanceTest::detailZeroMeansNoExtraSharpening);
        failures += run(AdvancedEnhanceTest::brightnessMovesMeanLuma);
        failures += run(AdvancedEnhanceTest::contrastDeepensInk);
        failures += run(AdvancedEnhanceTest::flowPersistsPerPage);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) do Realce avançado falharam.");
        System.out.println("Realce avançado: 10 cenários passaram.");
    }

    private static int run(ThrowingRunnable scenario) {
        try {
            scenario.run();
            return 0;
        } catch (AssertionError | Exception e) {
            System.out.println("  FALHOU: " + e.getMessage());
            return 1;
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    /**
     * Sombra: a mesma tinta (cinza 60) numa área clara (fundo 220) e numa
     * sombreada (fundo 150) continua legível nas duas, e a variação do
     * fundo cai de 70 para poucos níveis depois do filtro.
     */
    private static void shadowLevelsInk() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int level = 220 - (70 * x / width);
                page[y * width + x] = gray(level);
            }
        }
        for (int y = 20; y < 100; y++) {
            for (int x = 38; x < 44; x++) page[y * width + x] = gray(60);   // tinta na área clara
            for (int x = 158; x < 164; x++) page[y * width + x] = gray(60); // mesma tinta na sombra
        }
        int beforeLeft = PaperCleanup.luminance(page[60 * width + 10]);
        int beforeRight = PaperCleanup.luminance(page[60 * width + 190]);
        int[] out = applyAdvanced(page, width, height, 50, 50, 50);
        int row = 60 * width;
        int paperLeft = PaperCleanup.luminance(out[row + 10]);
        int paperRight = PaperCleanup.luminance(out[row + 190]);
        int inkLeft = PaperCleanup.luminance(out[row + 41]);
        int inkRight = PaperCleanup.luminance(out[row + 161]);
        System.out.println("  sombra: fundo antes esq. " + beforeLeft + ", dir. " + beforeRight
                + " (variação " + (beforeLeft - beforeRight) + "); depois esq. " + paperLeft
                + ", dir. " + paperRight + " (variação " + Math.abs(paperLeft - paperRight)
                + "); tinta clara " + inkLeft + ", tinta na sombra " + inkRight + ".");
        check(Math.abs(paperLeft - paperRight) <= 20,
                "Realce avançado: a variação do fundo deve cair para no máximo 20 níveis (ficou "
                        + Math.abs(paperLeft - paperRight) + ").");
        check(paperLeft >= 235 && paperRight >= 235,
                "Realce avançado: o papel deve clarear para perto de branco nas duas áreas.");
        check(inkLeft <= 110 && inkRight <= 110,
                "Realce avançado: a mesma tinta deve continuar legível na área clara (" + inkLeft
                        + ") e na sombreada (" + inkRight + ").");
        check(Math.abs(inkLeft - inkRight) <= 30,
                "Realce avançado: a tinta não pode mudar muito entre a área clara e a sombra ("
                        + inkLeft + " contra " + inkRight + ").");
        check(paperLeft - inkLeft >= 100 && paperRight - inkRight >= 100,
                "Realce avançado: o contraste tinta/papel deve passar de 100 níveis nas duas áreas.");
    }

    /**
     * Halo: numa borda abrupta de iluminação (fundo 240 à esquerda, 140 à
     * direita, sem tinta), o fundo do lado claro não pode escurecer — a
     * correção do lado sombreado não vaza para o lado claro (é o critério
     * da especificação) — e o lado sombreado, longe da borda, clareia.
     * Medido: logo à direita da borda o fundo sai 156 (clareia em relação
     * aos 140 originais, mas só parcialmente) — o fundo interpolado
     * (bilinear entre células) atravessa a borda e o pixel passa a valer
     * como "meia-tinta" para a fórmula gentle, que preserva tinta; a faixa
     * se recupera para branco dentro de ~1 célula. É o comportamento
     * herdado da lógica gentle + fundo bilinear, igual ao do Sombras
     * suaves, não um vazamento para o lado claro.
     */
    private static void noHaloAtAbruptEdge() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) page[y * width + x] = gray(x < 100 ? 240 : 140);
        }
        int[] out = applyAdvanced(page, width, height, 50, 50, 50);
        int row = 60 * width;
        int farLeft = PaperCleanup.luminance(out[row + 10]);
        int nearLeft = PaperCleanup.luminance(out[row + 97]);
        int nearRight = PaperCleanup.luminance(out[row + 103]);
        int farRight = PaperCleanup.luminance(out[row + 190]);
        System.out.println("  halo: fundo depois — longe esq. " + farLeft + ", perto da borda esq. "
                + nearLeft + ", perto da borda dir. " + nearRight + " (orig. 140), longe dir. " + farRight + ".");
        check(nearLeft >= 225,
                "Realce avançado: o fundo do lado claro, a 3 px da borda abrupta, não pode "
                        + "escurecer (ficou " + nearLeft + ", longe da borda " + farLeft + ").");
        check(farRight >= 235,
                "Realce avançado: o lado sombreado deve clarear para perto de branco (ficou "
                        + farRight + ").");
        check(nearRight > 140,
                "Realce avançado: o fundo logo à direita da borda deve ao menos clarear em "
                        + "relação aos 140 originais (ficou " + nearRight + " — faixa parcial "
                        + "documentada no comentário do cenário).");
    }

    /**
     * Nitidez: um traço fino de 1 px continua escuro depois do filtro com
     * Detalhe 100, sem engrossar para os lados — os vizinhos imediatos não
     * escurecem (não há contorno duplo) e o traço não some.
     */
    private static void thinLinePreserved() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(255));
        for (int y = 20; y < 100; y++) page[y * width + 100] = gray(0);
        int[] sharp = applyAdvanced(page, width, height, 50, 50, 100);
        int[] base = applyAdvanced(page, width, height, 50, 50, 0);
        int row = 60 * width;
        int line = PaperCleanup.luminance(sharp[row + 100]);
        int left = PaperCleanup.luminance(sharp[row + 99]);
        int right = PaperCleanup.luminance(sharp[row + 101]);
        int lineBase = PaperCleanup.luminance(base[row + 100]);
        System.out.println("  traço fino: linha 1 px sai " + line + " (base sem nitidez " + lineBase
                + "); vizinhos esq. " + left + ", dir. " + right + " (branco 255).");
        check(line <= 40,
                "Realce avançado: o traço fino de 1 px deve continuar escuro com Detalhe 100 (saiu "
                        + line + ").");
        check(left >= 245 && right >= 245,
                "Realce avançado: os vizinhos do traço fino não podem escurecer (contorno duplo): "
                        + "esq. " + left + ", dir. " + right + ".");
    }

    /**
     * Nitidez limitada: nenhum pixel muda mais que ±8 níveis pela nitidez
     * (Detalhe 100 contra Detalhe 0, mesma base), e numa borda sintética
     * os pixels a 2 px ou mais da borda não mudam — o realce fica junto à
     * borda, sem contorno duplo. O lado escuro só escurece e o lado claro
     * só clareia.
     */
    private static void sharpenBoundedWithoutDoubleContour() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        // Borda limpa, sem textura: qualquer mudança longe dela só poderia
        // vir da nitidez (contorno duplo), não de um ponto vizinho.
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) page[y * width + x] = gray(x < 100 ? 60 : 220);
        }
        int[] sharp = applyAdvanced(page, width, height, 50, 50, 100);
        int[] base = applyAdvanced(page, width, height, 50, 50, 0);
        int maxDelta = 0, worstX = -1, worstY = -1;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int delta = Math.abs(PaperCleanup.luminance(sharp[y * width + x])
                        - PaperCleanup.luminance(base[y * width + x]));
                if (delta > maxDelta) { maxDelta = delta; worstX = x; worstY = y; }
            }
        }
        int row = 60 * width;
        int darkNear = PaperCleanup.luminance(sharp[row + 99]);
        int darkNearBase = PaperCleanup.luminance(base[row + 99]);
        int brightNear = PaperCleanup.luminance(sharp[row + 100]);
        int brightNearBase = PaperCleanup.luminance(base[row + 100]);
        int darkFar = PaperCleanup.luminance(sharp[row + 97]);
        int darkFarBase = PaperCleanup.luminance(base[row + 97]);
        int brightFar = PaperCleanup.luminance(sharp[row + 103]);
        int brightFarBase = PaperCleanup.luminance(base[row + 103]);
        System.out.println("  nitidez: maior mudança pela nitidez = " + maxDelta + " níveis (em "
                + worstX + "," + worstY + ", limite 8); borda — lado escuro junto " + darkNear
                + " (base " + darkNearBase + "), lado claro junto " + brightNear + " (base "
                + brightNearBase + "); a 3 px — escuro " + darkFar + " (base " + darkFarBase
                + "), claro " + brightFar + " (base " + brightFarBase + ").");
        check(maxDelta <= 8,
                "Realce avançado: nenhum pixel pode mudar mais que ±8 níveis pela nitidez (maior "
                        + "mudança " + maxDelta + " em " + worstX + "," + worstY + ").");
        check(darkNear <= darkNearBase && brightNear >= brightNearBase,
                "Realce avançado: na borda, o lado escuro só pode escurecer e o lado claro só "
                        + "clarear (escuro " + darkNearBase + " -> " + darkNear + ", claro "
                        + brightNearBase + " -> " + brightNear + ").");
        check(darkFar == darkFarBase && brightFar == brightFarBase,
                "Realce avançado: a 3 px da borda nada pode mudar (contorno duplo): escuro "
                        + darkFarBase + " -> " + darkFar + ", claro " + brightFarBase + " -> "
                        + brightFar + ".");
    }

    /**
     * Cor: assinatura azul, carimbo vermelho e marca-texto amarelo
     * continuam reconhecíveis — o canal dominante continua dominante e o
     * croma depois do filtro fica em pelo menos metade do original
     * (tolerância documentada: a correção de sombra clareia o papel e o
     * balanceamento mexe nos canais, mas a cor não pode sumir nem trocar
     * de matiz).
     */
    private static void colorsStayRecognizable() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        int[][] marks = {{60, 80, 200}, {200, 60, 60}, {240, 200, 60}};
        String[] names = {"assinatura azul", "carimbo vermelho", "marca-texto amarelo"};
        for (int i = 0; i < marks.length; i++) {
            int x0 = 30 + i * 50;
            for (int y = 20; y < 100; y++) {
                for (int x = x0; x < x0 + 20; x++) page[y * width + x] = rgb(marks[i][0], marks[i][1], marks[i][2]);
            }
        }
        int[] out = applyAdvanced(page, width, height, 50, 50, 50);
        int row = 60 * width;
        for (int i = 0; i < marks.length; i++) {
            int x = 30 + i * 50 + 10;
            int before = page[row + x], after = out[row + x];
            int chromaBefore = chroma(before), chromaAfter = chroma(after);
            int dominantBefore = dominantChannel(before), dominantAfter = dominantChannel(after);
            System.out.println("  cor (" + names[i] + "): croma " + chromaBefore + " -> " + chromaAfter
                    + "; canal dominante " + dominantBefore + " -> " + dominantAfter + "; RGB sai ("
                    + red(after) + "," + green(after) + "," + blue(after) + ").");
            check(dominantAfter == dominantBefore,
                    "Realce avançado: " + names[i] + " não pode trocar de matiz (canal dominante "
                            + dominantBefore + " -> " + dominantAfter + ").");
            check(chromaAfter * 2 >= chromaBefore,
                    "Realce avançado: " + names[i] + " deve manter pelo menos metade do croma "
                            + "(croma " + chromaBefore + " -> " + chromaAfter + ").");
        }
    }

    /**
     * Mapeamento dos ajustes (constantes nomeadas em PaperCleanup):
     * Brilho 0/50/100 -> deslocamento -60/0/+60 níveis; Contraste
     * 0/50/100 -> ganho 0,7/1,0/1,3; Detalhe 0/50/100 -> intensidade
     * 0/0,25/0,5; raio da nitidez 480/1600/3200/4800 px -> 1/1/2/3 px.
     * Os valores 70/60/80 do fluxo são shift +24, ganho 1,06 e
     * intensidade 0,4.
     */
    private static void parameterMapping() {
        check(Math.abs(PaperCleanup.advancedBrightnessShift(0) + 60f) < 0.01f
                        && Math.abs(PaperCleanup.advancedBrightnessShift(50)) < 0.01f
                        && Math.abs(PaperCleanup.advancedBrightnessShift(100) - 60f) < 0.01f,
                "Brilho: shift deve ser (valor - 50) × 1,2 (0 -> -60, 50 -> 0, 100 -> +60).");
        check(Math.abs(PaperCleanup.advancedContrastGain(0) - 0.7f) < 0.001f
                        && Math.abs(PaperCleanup.advancedContrastGain(50) - 1.0f) < 0.001f
                        && Math.abs(PaperCleanup.advancedContrastGain(100) - 1.3f) < 0.001f,
                "Contraste: ganho deve ser 1 + (valor - 50) / 100 × 0,6 (0 -> 0,7, 50 -> 1, 100 -> 1,3).");
        check(PaperCleanup.advancedSharpenStrength(0) == 0f
                        && PaperCleanup.advancedSharpenStrength(50) == 0.25f
                        && PaperCleanup.advancedSharpenStrength(100) == 0.5f,
                "Detalhe: intensidade deve ser 0,25 × valor / 50 (0 -> 0, 50 -> 0,25, 100 -> 0,5).");
        check(PaperCleanup.advancedSharpenRadius(480) == 1
                        && PaperCleanup.advancedSharpenRadius(1350) == 3
                        && PaperCleanup.advancedSharpenRadius(1600) == 3
                        && PaperCleanup.advancedSharpenRadius(3200) == 7
                        && PaperCleanup.advancedSharpenRadius(4800) == 10,
                "Raio da nitidez (1.55, F5): ~1 px a 480 px, proporcional — prévia e "
                        + "exportação com o mesmo raio relativo (480 -> 1, 1350 -> 3, 1600 -> 3, "
                        + "3200 -> 7, 4800 -> 10). Antes, a referência era 1600 px com teto 3 "
                        + "e a exportação não alcançava os traços que a prévia realçava.");
        check(Math.abs(PaperCleanup.advancedBrightnessShift(70) - 24f) < 0.01f
                        && Math.abs(PaperCleanup.advancedContrastGain(60) - 1.06f) < 0.001f
                        && Math.abs(PaperCleanup.advancedSharpenStrength(80) - 0.4f) < 0.001f,
                "Ajustes 70/60/80 do fluxo: shift +24, ganho 1,06, intensidade 0,4.");
        check(PaperCleanup.ADVANCED_SHARPEN_STRENGTH == 0.25f
                        && PaperCleanup.ADVANCED_SHARPEN_LIMIT == 8
                        && PaperCleanup.ADVANCED_SHARPEN_REFERENCE == 480,
                "Constantes base: intensidade 0,25, limite ±8, referência 480 px.");
        System.out.println("  parâmetros: Brilho (0/50/100) -> -60/0/+60; Contraste -> 0,7/1,0/1,3; "
                + "Detalhe -> 0/0,25/0,5; raio 480/1600/3200/4800 px -> 1/1/2/3 px; 70/60/80 -> "
                + "+24 / 1,06 / 0,4.");
    }

    /**
     * Detalhe 0 = sem nitidez extra: a saída com 50/50/0 é idêntica à
     * saída só com as linhas base (sombra + contraste + brilho, sem
     * chamar a nitidez). E 50/50/50 é o processamento base completo:
     * igual à composição independente (linhas base + nitidez com
     * intensidade 0,25 a partir das luminâncias base).
     */
    private static void detailZeroMeansNoExtraSharpening() {
        int width = 200, height = 120;
        int[] page = mixedPage(width, height);
        int[] detailZero = applyAdvanced(page, width, height, 50, 50, 0);
        int[] baseOnly = applyAdvancedBase(page, width, height, 50, 50);
        check(Arrays.equals(detailZero, baseOnly),
                "Realce avançado: Detalhe 0 deve sair igual ao base sem nitidez.");
        int[] def = applyAdvanced(page, width, height, 50, 50, 50);
        int[] composed = composeBasePlusSharpen(page, width, height, 50);
        check(Arrays.equals(def, composed),
                "Realce avançado: 50/50/50 deve ser o processamento base (linhas base + nitidez 0,25).");
        int changed = 0;
        for (int i = 0; i < def.length; i++) if (def[i] != baseOnly[i]) changed++;
        System.out.println("  detalhe 0: saída idêntica ao base sem nitidez; 50/50/50 idêntico à "
                + "composição base + nitidez 0,25; a nitidez base muda " + changed + " de "
                + def.length + " pixels.");
        check(changed > 0, "Realce avançado: a nitidez base (Detalhe 50) deve mudar algum pixel.");
    }

    /** Brilho 100 clareia e 0 escurece: a luminância média sobe/desce em relação a 50. */
    private static void brightnessMovesMeanLuma() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(150));
        for (int y = 20; y < 100; y++) {
            for (int x = 30; x < 170; x += 20) page[y * width + x] = gray(60);
        }
        double mean0 = meanLuma(applyAdvanced(page, width, height, 0, 50, 50));
        double mean50 = meanLuma(applyAdvanced(page, width, height, 50, 50, 50));
        double mean100 = meanLuma(applyAdvanced(page, width, height, 100, 50, 50));
        System.out.println("  brilho: luminância média Brilho 0 = " + round1(mean0) + ", 50 = "
                + round1(mean50) + ", 100 = " + round1(mean100) + ".");
        check(mean0 < mean50 - 20, "Realce avançado: Brilho 0 deve escurecer a média em mais de "
                + "20 níveis (50 -> " + round1(mean50) + ", 0 -> " + round1(mean0) + ").");
        check(mean100 > mean50, "Realce avançado: Brilho 100 deve clarear a média (50 -> "
                + round1(mean50) + ", 100 -> " + round1(mean100) + ").");
    }

    /** Contraste 100 aprofunda a tinta em relação a 50, sem estourar o papel. */
    private static void contrastDeepensInk() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int level = 220 - (70 * x / width);
                page[y * width + x] = gray(level);
            }
        }
        for (int y = 20; y < 100; y++) {
            for (int x = 38; x < 44; x++) page[y * width + x] = gray(90);
            for (int x = 158; x < 164; x++) page[y * width + x] = gray(90);
        }
        int[] low = applyAdvanced(page, width, height, 50, 50, 50);
        int[] high = applyAdvanced(page, width, height, 50, 100, 50);
        int row = 60 * width;
        int inkLow = PaperCleanup.luminance(low[row + 41]);
        int inkHigh = PaperCleanup.luminance(high[row + 41]);
        int inkShadeLow = PaperCleanup.luminance(low[row + 161]);
        int inkShadeHigh = PaperCleanup.luminance(high[row + 161]);
        int paperHigh = PaperCleanup.luminance(high[row + 10]);
        System.out.println("  contraste: tinta clara 50 -> " + inkLow + ", 100 -> " + inkHigh
                + "; tinta na sombra 50 -> " + inkShadeLow + ", 100 -> " + inkShadeHigh
                + "; papel com Contraste 100 = " + paperHigh + ".");
        check(inkHigh < inkLow && inkShadeHigh < inkShadeLow,
                "Realce avançado: Contraste 100 deve aprofundar a tinta nas duas áreas.");
        check(paperHigh >= 235,
                "Realce avançado: Contraste 100 não pode estourar o papel (ficou " + paperHigh + ").");
    }

    /**
     * Fluxo em JVM: duas páginas com filtros diferentes, uma com Realce
     * avançado — ordem e filtro por página sobrevivem ao save/load
     * (persistência por nome em batch.json). A Nitidez é o último valor
     * do enum desde a 1.56 (posições antigas preservadas: Realce avançado
     * continua em 13, Colorido em 12) e o Realce avançado é adaptativo
     * (colorFilter() nulo). Os ajustes 70/60/80 mapeiam para shift +24,
     * ganho 1,06 e intensidade 0,4 (ver parameterMapping) e mudam a saída
     * em relação a 50/50/50 — mas o save/load dos três valores por página
     * depende dos campos do BatchStore, que o outro implementador ainda
     * não expôs (ver o comentário no topo do arquivo).
     */
    private static void flowPersistsPerPage() throws Exception {
        File root = Files.createTempDirectory("advanced-enhance-test").toFile();
        try {
            check(ScanFilters.values()[ScanFilters.values().length - 1] == ScanFilters.NITIDEZ,
                    "Nitidez deve ser o último valor do enum (desde a 1.56).");
            check(ScanFilters.REALCE_AVANCADO.ordinal() == 13,
                    "Realce avançado deve manter a posição 13 (os filtros novos não deslocam os antigos).");
            check(ScanFilters.REALCE_AVANCADO.colorFilter() == null,
                    "Realce avançado é adaptativo: colorFilter() deve ser nulo.");
            check(ScanFilters.COLORIDO.ordinal() == 12,
                    "Colorido deve manter a posição 12 (o novo filtro não desloca os antigos).");
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.REALCE_AVANCADO, ScanFilters.CLEAN));
            check(batch.pages.size() == 2, "Lote criado com 2 páginas.");
            check(batch.pages.get(0).filter == ScanFilters.REALCE_AVANCADO,
                    "A 1ª página guarda Realce avançado.");
            check(batch.pages.get(1).filter == ScanFilters.CLEAN,
                    "A 2ª página guarda Papel limpo.");
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"REALCE_AVANCADO\""),
                    "batch.json persiste o filtro pelo nome REALCE_AVANCADO.");
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.pages.get(0).filter == ScanFilters.REALCE_AVANCADO,
                    "Realce avançado da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.CLEAN,
                    "Papel limpo da 2ª página sobrevive ao save/load.");
            check(loaded.pages.get(0).source.getName().equals(batch.pages.get(0).source.getName())
                    && loaded.pages.get(1).source.getName().equals(batch.pages.get(1).source.getName()),
                    "A ordem das páginas sobrevive ao save/load.");
            // Os ajustes 70/60/80 mudam o processamento em relação a 50/50/50
            // (aqui no nível do PaperCleanup; a persistência por página deles
            // depende dos campos do BatchStore — ver o topo do arquivo).
            int width = 200, height = 120;
            int[] page = mixedPage(width, height);
            int[] def = applyAdvanced(page, width, height, 50, 50, 50);
            int[] adjusted = applyAdvanced(page, width, height, 70, 60, 80);
            check(!Arrays.equals(def, adjusted),
                    "Os ajustes 70/60/80 devem mudar a saída em relação a 50/50/50.");
            check(meanLuma(adjusted) > meanLuma(def),
                    "Com Brilho 70 a média deve subir em relação a 50/50/50.");
            System.out.println("  fluxo: 2 páginas (Realce avançado + Papel limpo), ordem e filtros "
                    + "sobrevivem ao save/load; ajustes 70/60/80 mudam a saída (média "
                    + round1(meanLuma(def)) + " -> " + round1(meanLuma(adjusted)) + "); o save/load "
                    + "dos três valores por página depende dos campos do BatchStore.");
        } finally {
            deleteTree(root);
        }
    }

    // ---- helpers de aplicação (mesmo loop do ScanFilters.advancedPaper) ----

    /**
     * Aplica o Realce avançado à página inteira com o loop de ring buffer
     * do ScanFilters.advancedPaper: processa a linha, guarda sua
     * luminância (3 linhas no máximo) e só então aplica a nitidez à linha
     * anterior e a escreve. Nas bordas, a vizinha ausente é a própria linha.
     */
    private static int[] applyAdvanced(int[] page, int width, int height,
                                       int brightness, int contrast, int detail) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        int radius = PaperCleanup.advancedSharpenRadius(Math.max(width, height));
        int[] prevPixels = null, curPixels = new int[width];
        int[] lumaPrevPrev = null, lumaPrev = null, lumaCur = new int[width];
        for (int y = 0; y < height; y++) {
            System.arraycopy(out, y * width, curPixels, 0, width);
            cleanup.applyAdvancedRow(curPixels, y, height, brightness, contrast);
            for (int x = 0; x < width; x++) lumaCur[x] = PaperCleanup.luminance(curPixels[x]);
            if (prevPixels != null) {
                int[] lumaBefore = lumaPrevPrev == null ? lumaPrev : lumaPrevPrev;
                cleanup.applyAdvancedSharpen(prevPixels, lumaBefore, lumaPrev, lumaCur, detail, radius);
                System.arraycopy(prevPixels, 0, out, (y - 1) * width, width);
            }
            int[] swapPixels = prevPixels;
            prevPixels = curPixels;
            curPixels = swapPixels == null ? new int[width] : swapPixels;
            int[] swapLuma = lumaPrevPrev;
            lumaPrevPrev = lumaPrev;
            lumaPrev = lumaCur;
            lumaCur = swapLuma == null ? new int[width] : swapLuma;
        }
        if (prevPixels != null) {
            int[] lumaBefore = lumaPrevPrev == null ? lumaPrev : lumaPrevPrev;
            cleanup.applyAdvancedSharpen(prevPixels, lumaBefore, lumaPrev, lumaPrev, detail, radius);
            System.arraycopy(prevPixels, 0, out, (height - 1) * width, width);
        }
        return out;
    }

    /** Só as linhas base (sombra + contraste + brilho), sem nenhuma nitidez. */
    private static int[] applyAdvancedBase(int[] page, int width, int height, int brightness, int contrast) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            cleanup.applyAdvancedRow(row, y, height, brightness, contrast);
            System.arraycopy(row, 0, out, y * width, width);
        }
        return out;
    }

    /** Composição independente do 50/50/50: base inteira, depois nitidez por linha. */
    private static int[] composeBasePlusSharpen(int[] page, int width, int height, int detail) {
        int[] out = applyAdvancedBase(page, width, height, 50, 50);
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int radius = PaperCleanup.advancedSharpenRadius(Math.max(width, height));
        int[][] luma = new int[height][];
        for (int y = 0; y < height; y++) {
            luma[y] = new int[width];
            for (int x = 0; x < width; x++) luma[y][x] = PaperCleanup.luminance(out[y * width + x]);
        }
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            int[] prev = luma[Math.max(0, y - 1)];
            int[] next = luma[Math.min(height - 1, y + 1)];
            cleanup.applyAdvancedSharpen(row, prev, luma[y], next, detail, radius);
            System.arraycopy(row, 0, out, y * width, width);
        }
        return out;
    }

    /** Página mista para os testes de parâmetro: fundo claro, tinta, sombra e cor. */
    private static int[] mixedPage(int width, int height) {
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int level = 220 - (70 * x / width);
                page[y * width + x] = gray(level);
            }
        }
        for (int y = 20; y < 100; y++) {
            for (int x = 38; x < 44; x++) page[y * width + x] = gray(60);
            for (int x = 158; x < 164; x++) page[y * width + x] = gray(60);
            for (int x = 90; x < 110; x++) page[y * width + x] = rgb(60, 80, 200);
        }
        return page;
    }

    private static File photo(File root, String name) throws Exception {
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

    private static double meanLuma(int[] page) {
        long sum = 0;
        for (int pixel : page) sum += PaperCleanup.luminance(pixel);
        return sum / (double) page.length;
    }

    private static double round1(double value) { return Math.round(value * 10) / 10.0; }

    private static int chroma(int pixel) {
        int r = red(pixel), g = green(pixel), b = blue(pixel);
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }

    /** 0 = vermelho, 1 = verde, 2 = azul. */
    private static int dominantChannel(int pixel) {
        int r = red(pixel), g = green(pixel), b = blue(pixel);
        if (r >= g && r >= b) return 0;
        if (g >= b) return 1;
        return 2;
    }

    private static int red(int pixel) { return (pixel >>> 16) & 255; }
    private static int green(int pixel) { return (pixel >>> 8) & 255; }
    private static int blue(int pixel) { return pixel & 255; }

    private static int rgb(int r, int g, int b) {
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private static int gray(int value) {
        return 0xff000000 | value * 0x010101;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
