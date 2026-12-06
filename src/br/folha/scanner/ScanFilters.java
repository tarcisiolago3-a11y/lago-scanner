package br.folha.scanner;

import android.graphics.Bitmap;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;

enum ScanFilters {
    CLEAN("Papel limpo"), BLACK_WHITE("Preto e branco"), ORIGINAL("Original"), ENHANCE("Realçar"),
    HIGH_CONTRAST("Alto contraste"), LIGHTEN("Clarear"),
    WARM("Papel quente"), INK_BLUE("Tinta azul"),
    GRAY("Cinza"), INVERT("Invertido"), SHADOW("Sombras suaves"),
    /** 1.50, por último: acrescentar filtros no fim preserva as posições (e o filtro padrão por nome) existentes. */
    PB_DOCUMENT("PB Documento"),
    /** 1.51, por último, pelo mesmo motivo: acrescentar no fim preserva todas as posições existentes. */
    COLORIDO("Colorido"),
    /** 1.52, por último, pelo mesmo motivo: acrescentar no fim preserva todas as posições existentes. */
    REALCE_AVANCADO("Realce avançado"),
    /** 1.56, por último, pelo mesmo motivo: PB Adaptativo (limiar de Bradley, fator 0,85). */
    PB_ADAPTATIVO("PB Adaptativo"),
    /** 1.56, por último: Cinza (luma) — "Cinza" já existe (GRAY, matriz de saturação 0), então o título distingue os dois. */
    CINZA("Cinza (luma)"),
    /** 1.56, por último: Colorido Adaptativo (flat-field local + Colorido). */
    COLORIDO_ADAPTATIVO("Colorido Adaptativo"),
    /** 1.56, por último: Nitidez (unsharp mask por partes, inspirada no sharpEnhance). */
    NITIDEZ("Nitidez");

    final String title;

    ScanFilters(String title) { this.title = title; }

    ColorFilter colorFilter() {
        if (this == ORIGINAL || this == CLEAN || this == BLACK_WHITE || this == SHADOW
                || this == PB_DOCUMENT || this == COLORIDO || this == REALCE_AVANCADO
                || this == PB_ADAPTATIVO || this == CINZA || this == COLORIDO_ADAPTATIVO
                || this == NITIDEZ) return null;
        ColorMatrix matrix = new ColorMatrix();
        if (this == GRAY) matrix.setSaturation(0);
        if (this == ENHANCE) {
            matrix.setSaturation(1.2f);
            matrix.postConcat(tone(1.27f, -23));
        }
        if (this == HIGH_CONTRAST) {
            matrix.setSaturation(1.12f);
            matrix.postConcat(tone(1.48f, -46));
        }
        if (this == LIGHTEN) matrix.postConcat(tone(1.05f, 24));
        if (this == WARM) {
            matrix.postConcat(new ColorMatrix(new float[] {
                1.06f, 0, 0, 0, 8,
                0, 1.01f, 0, 0, 4,
                0, 0, 0.88f, 0, -6,
                0, 0, 0, 1, 0
            }));
        }
        if (this == INK_BLUE) {
            matrix.setSaturation(1.18f);
            matrix.postConcat(new ColorMatrix(new float[] {
                1.14f, 0, 0, 0, -22,
                0, 1.19f, 0, 0, -18,
                0, 0, 1.34f, 0, -10,
                0, 0, 0, 1, 0
            }));
        }
        if (this == INVERT) {
            matrix.postConcat(tone(-1f, 255f));
        }
        return new ColorMatrixColorFilter(matrix);
    }

    private static ColorMatrix tone(float gain, float lift) {
        return new ColorMatrix(new float[] {
            gain, 0, 0, 0, lift, 0, gain, 0, 0, lift,
            0, 0, gain, 0, lift, 0, 0, 0, 1, 0
        });
    }

    /** Aplica o filtro com os ajustes do painel (Brilho / Contraste / Detalhe, 0–100, 50 = neutro). */
    void applyAdaptive(Bitmap page) {
        applyAdaptive(page, 50, 50, 50);
    }

    /**
     * Como {@link #applyAdaptive(Bitmap)}, com os ajustes do painel. Os
     * ajustes são uma etapa compartilhada (1.53), aplicada DEPOIS do filtro
     * ativo, qualquer que ele seja: primeiro o filtro processa (adaptativo
     * por linhas ou matriz de cor — esta já aplicada no desenho por quem
     * chama, ver CropView.renderPage), depois a etapa de ajuste aplica
     * Brilho, Contraste e Detalhe sobre o resultado, com os mesmos
     * mapeamentos da 1.52 (ver PaperCleanup). Com 50/50/50 a etapa é um
     * no-op e o resultado é o da 1.52.
     *
     * O Realce avançado mantém o passo único da 1.52 (correção de sombra
     * + ajustes na mesma passada, com a mesma matemática de
     * {@link PaperCleanup#adjustTone}) de propósito: separar base e ajuste
     * em duas passadas arredondaria a linha duas vezes e mudaria o
     * resultado não-neutro em ±1 nível. Os outros filtros usam a etapa
     * compartilhada ({@link #applyAdjustments}), que reaproveita o mesmo
     * {@code adjustTone} e a mesma nitidez.
     */
    void applyAdaptive(Bitmap page, int brightness, int contrast, int detail) {
        if (this == REALCE_AVANCADO) {
            advancedPaper(page, brightness, contrast, detail);
            return;
        }
        // Nitidez (1.56) e PB Adaptativo (1.56) têm loops próprios por
        // Bitmap (referência desfocada e imagem integral em streaming) e
        // não usam a estimativa de papel do PaperCleanup.
        if (this == NITIDEZ) {
            nitidezPaper(page);
        } else if (this == PB_ADAPTATIVO) {
            pbAdaptativoPaper(page);
        } else if (this == CLEAN || this == BLACK_WHITE || this == SHADOW || this == PB_DOCUMENT
                || this == COLORIDO || this == CINZA || this == COLORIDO_ADAPTATIVO) {
            cleanPaper(page);
        }
        // ORIGINAL e filtros de matriz: sem passo adaptativo — a matriz já
        // foi aplicada no desenho por quem chama (CropView.renderPage).
        if (brightness == 50 && contrast == 50 && detail == 50) return;
        applyAdjustments(page, brightness, contrast, detail);
    }

    /**
     * Etapa de ajuste compartilhada (1.53) sobre a página já filtrada:
     * Brilho/Contraste por linha e nitidez com ring buffer de 3 linhas,
     * sem copiar a imagem inteira. Só chamada com ajustes não-neutros —
     * com 50/50/50 o chamador retorna antes.
     */
    private void applyAdjustments(Bitmap page, int brightness, int contrast, int detail) {
        PaperCleanup cleanup = sampleCleanup(page);
        processWithSharpen(page, cleanup,
                (paper, row, y, height) -> paper.applyAdjustRow(row, y, height, brightness, contrast),
                PaperCleanup.adjustSharpenStrength(detail, 0f));
    }

    /**
     * Amostra da página para estimar o fundo (até 960 px no lado maior, a
     * mesma amostragem dos outros filtros). O Bitmap da amostra é
     * reciclado aqui; o chamador fica com o PaperCleanup.
     */
    private static PaperCleanup sampleCleanup(Bitmap page) {
        int width = page.getWidth(), height = page.getHeight();
        float scale = Math.min(1f, 960f / Math.max(width, height));
        int sampleWidth = Math.max(1, Math.round(width * scale));
        int sampleHeight = Math.max(1, Math.round(height * scale));
        Bitmap sample = Bitmap.createScaledBitmap(page, sampleWidth, sampleHeight, true);
        try {
            int[] pixels = new int[sampleWidth * sampleHeight];
            sample.getPixels(pixels, 0, sampleWidth, 0, 0, sampleWidth, sampleHeight);
            return new PaperCleanup(pixels, sampleWidth, sampleHeight);
        } finally {
            if (sample != page) sample.recycle();
        }
    }

    /** Um passo por linha sobre a página (filtro ou ajuste), no loop com nitidez. */
    private interface RowStep {
        void apply(PaperCleanup cleanup, int[] row, int y, int height);
    }

    /**
     * Loop de processamento por linhas com nitidez (1.53): cada linha é
     * processada pelo passo, sua luminância entra num ring buffer de 3
     * linhas, e só então a linha anterior recebe a nitidez e é escrita —
     * o mesmo padrão do Realce avançado da 1.52, sem copiar a imagem
     * inteira nem guardar um plano de luminância da página. Nas bordas da
     * página, a vizinha ausente é a própria linha. Com intensidade de
     * nitidez zero, as linhas saem sem nitidez (ver
     * {@link PaperCleanup#applySharpen}).
     */
    private void processWithSharpen(Bitmap page, PaperCleanup cleanup, RowStep step, float sharpenStrength) {
        int width = page.getWidth(), height = page.getHeight();
        int radius = PaperCleanup.advancedSharpenRadius(Math.max(width, height));
        int[] prevPixels = null, curPixels = new int[width];
        int[] lumaPrevPrev = null, lumaPrev = null, lumaCur = new int[width];
        for (int y = 0; y < height; y++) {
            page.getPixels(curPixels, 0, width, 0, y, width, 1);
            step.apply(cleanup, curPixels, y, height);
            for (int x = 0; x < width; x++) lumaCur[x] = PaperCleanup.luminance(curPixels[x]);
            if (prevPixels != null) {
                int[] lumaBefore = lumaPrevPrev == null ? lumaPrev : lumaPrevPrev;
                cleanup.applySharpen(prevPixels, lumaBefore, lumaPrev, lumaCur, sharpenStrength, radius);
                page.setPixels(prevPixels, 0, width, 0, y - 1, width, 1);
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
            cleanup.applySharpen(prevPixels, lumaBefore, lumaPrev, lumaPrev, sharpenStrength, radius);
            page.setPixels(prevPixels, 0, width, 0, height - 1, width, 1);
        }
    }

    /**
     * Realce avançado sobre o Bitmap: estima o fundo numa amostra de até
     * 960 px (a mesma amostragem dos outros filtros) e processa linha a
     * linha. A nitidez precisa das linhas vizinhas, então a escrita é
     * adiada em uma linha: cada linha é processada (sombra + contraste +
     * brilho), sua luminância entra num ring buffer de 3 linhas, e só
     * então a linha anterior recebe a nitidez e é escrita — nunca se copia
     * a imagem inteira nem se guarda um plano de luminância da página.
     */
    private void advancedPaper(Bitmap page, int brightness, int contrast, int detail) {
        PaperCleanup cleanup = sampleCleanup(page);
        processWithSharpen(page, cleanup,
                (paper, row, y, height) -> paper.applyAdvancedRow(row, y, height, brightness, contrast),
                PaperCleanup.advancedSharpenStrength(detail));
    }

    private void cleanPaper(Bitmap page) {
        // Colorido Adaptativo (1.56): a correção flat-field roda ANTES da
        // amostragem do PaperCleanup, para a limpeza de papel da etapa 2
        // ver a imagem já corrigida (e não a original sombreada).
        if (this == COLORIDO_ADAPTATIVO) adaptiveFlatField(page);
        int width = page.getWidth(), height = page.getHeight();
        PaperCleanup cleanup = sampleCleanup(page);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            page.getPixels(row, 0, width, 0, y, width, 1);
            if (this == BLACK_WHITE) cleanup.applyBlackWhiteRow(row, y, height);
            else if (this == PB_DOCUMENT) cleanup.applyPbDocumentRow(row, y, height);
            else if (this == COLORIDO || this == COLORIDO_ADAPTATIVO) cleanup.applyColorRow(row, y, height);
            else if (this == CINZA) cleanup.applyCinzaRow(row, y, height);
            else cleanup.applyRow(row, y, height, this == SHADOW);
            page.setPixels(row, 0, width, 0, y, width, 1);
        }
    }

    /**
     * Nitidez sobre o Bitmap (1.56): anel de 3 linhas-fonte; a linha do
     * meio só é processada quando a linha de baixo já foi lida (a
     * referência é o blur 3x3). Nas bordas da página, a vizinha ausente é
     * a própria linha — o mesmo padrão da nitidez do Realce avançado. A
     * força segue {@link PaperCleanup#sharpenStrength(int)} por minDim.
     * Não há cópia da imagem inteira: só 3 linhas-fonte + 1 de saída.
     */
    private void nitidezPaper(Bitmap page) {
        int width = page.getWidth(), height = page.getHeight();
        int strength = PaperCleanup.sharpenStrength(Math.min(width, height));
        int[][] ring = new int[3][width];
        int[] outRow = new int[width];
        for (int y = 0; y < height; y++) {
            page.getPixels(ring[y % 3], 0, width, 0, y, width, 1);
            if (y == 0) continue;
            int mid = y - 1;
            int[] prevRow = mid == 0 ? ring[0] : ring[(mid - 1) % 3];
            int[] curRow = ring[mid % 3];
            int[] nextRow = ring[y % 3];
            PaperCleanup.applyNitidezRows(outRow, prevRow, curRow, nextRow, strength);
            page.setPixels(outRow, 0, width, 0, mid, width, 1);
        }
        if (height == 1) {
            PaperCleanup.applyNitidezRows(outRow, ring[0], ring[0], ring[0], strength);
            page.setPixels(outRow, 0, width, 0, 0, width, 1);
        } else if (height > 1) {
            int last = height - 1;
            int[] prevRow = ring[(last - 1) % 3];
            int[] curRow = ring[last % 3];
            PaperCleanup.applyNitidezRows(outRow, prevRow, curRow, curRow, strength);
            page.setPixels(outRow, 0, width, 0, last, width, 1);
        }
    }

    /**
     * PB Adaptativo sobre o Bitmap (1.56): limiar de Bradley em streaming
     * (ver {@link AdaptiveBinarizer}). Cada linha é lida duas vezes — uma
     * para alimentar a integral, outra na hora de emitir — em vez de
     * guardar as linhas em cinza ou a integral inteira (que, em
     * exportação de 4800 px, teria ~120 MB em float32).
     */
    private void pbAdaptativoPaper(Bitmap page) {
        int width = page.getWidth(), height = page.getHeight();
        int radius = AdaptiveBinarizer.windowRadius(Math.min(width, height));
        AdaptiveBinarizer binarizer = new AdaptiveBinarizer(width, height, radius);
        int[] row = new int[width];
        int[] gray = new int[width];
        int[] out = new int[width];
        int nextOutput = 0;
        for (int y = 0; y < height; y++) {
            page.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) gray[x] = PaperCleanup.luminance(row[x]);
            binarizer.feedRow(y, gray);
            while (nextOutput < height && binarizer.canOutput(nextOutput)) {
                page.getPixels(row, 0, width, 0, nextOutput, width, 1);
                for (int x = 0; x < width; x++) gray[x] = PaperCleanup.luminance(row[x]);
                binarizer.outputRow(nextOutput, gray, out);
                page.setPixels(out, 0, width, 0, nextOutput, width, 1);
                nextOutput++;
            }
        }
    }

    /**
     * Colorido Adaptativo, etapa 1 (1.56): correção flat-field do Bitmap.
     * O fundo local é estimado por downscale + filtro de máximo 5×5 (o papel
     * mais claro da vizinhança, que ignora tinta e manchas) + box blur: a
     * miniatura tem lado menor ~32 px (fator = raio/2, então o blur de raio 2
     * na miniatura equivale ao raio cheio na original — ver
     * {@link PaperCleanup#flatFieldRadius(int)}), e o downscale é o
     * createScaledBitmap bilinear, nativo e sem copiar a página inteira.
     * Depois, cada linha é corrigida amostrando a miniatura desfocada.
     */
    private void adaptiveFlatField(Bitmap page) {
        int width = page.getWidth(), height = page.getHeight();
        int radius = PaperCleanup.flatFieldRadius(Math.min(width, height));
        float scale = radius / 2f;
        int smallWidth = Math.max(1, Math.round(width / scale));
        int smallHeight = Math.max(1, Math.round(height / scale));
        Bitmap small = Bitmap.createScaledBitmap(page, smallWidth, smallHeight, true);
        int[] smallPixels;
        try {
            smallPixels = new int[smallWidth * smallHeight];
            small.getPixels(smallPixels, 0, smallWidth, 0, 0, smallWidth, smallHeight);
        } finally {
            small.recycle();
        }
        int[] blurred = PaperCleanup.boxBlurSmall(
                PaperCleanup.maxFilterSmall(smallPixels, smallWidth, smallHeight),
                smallWidth, smallHeight);
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            page.getPixels(row, 0, width, 0, y, width, 1);
            PaperCleanup.applyFlatFieldRow(row, y, width, height, blurred, smallWidth, smallHeight);
            page.setPixels(row, 0, width, 0, y, width, 1);
        }
    }
}
