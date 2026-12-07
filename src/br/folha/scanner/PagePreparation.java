package br.folha.scanner;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import java.io.IOException;

/**
 * Preparo de imagem de uma página: decodificação com orçamento de pixels,
 * detecção e refinamento do recorte, e as prévias com filtros do editor.
 *
 * Extraído da MainActivity (Lago Scanner 1.32) sem mudar comportamento:
 * a MainActivity continua dona do fluxo (editor, lote, exportação) e usa
 * esta classe só para preparar a imagem da página.
 *
 * O pico de memória aqui é a imagem de trabalho, limitada por
 * {@link #decodeForCrop}: lado maior de até 4800 px e no máximo
 * {@code maxMemory() / 12} pixels. As prévias do editor têm 480 px
 * (cerca de 1,2 MB cada em ARGB_8888); as seis cópias com filtro
 * (limpo, preto e branco, sombra, PB Documento, Colorido, Realce avançado)
 * são mantidas ao mesmo tempo de propósito, para a troca instantânea de
 * filtro no editor — juntas somam menos de 8 MB, muito abaixo da imagem
 * de trabalho.
 */
final class PagePreparation {
    private PagePreparation() {}

    /**
     * Decodifica a foto para o trabalho de recorte/exportação: preserva
     * detalhe para recortes fechados (até 2x o limite de exportação),
     * com um teto separado de pixels para não estourar a memória.
     */
    static Bitmap decodeForCrop(ImageDecoder.Source input, int outputLimit) throws IOException {
        // Keep sampling detail for tight crops, with a separate bound on the working bitmap.
        int workingLimit = Math.min(4800, 2 * outputLimit);
        long pixelBudget = Runtime.getRuntime().maxMemory() / 12;
        return decodeBitmap(input, workingLimit, pixelBudget);
    }

    static Bitmap decodeBitmap(ImageDecoder.Source input, int limit) throws IOException {
        return decodeBitmap(input, limit, Long.MAX_VALUE);
    }

    static Bitmap decodeBitmap(ImageDecoder.Source input, int limit, long pixelBudget) throws IOException {
        return ImageDecoder.decodeBitmap(input,
                (decoder, info, source) -> {
                    int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                    double bySide = limit / (double) Math.max(width, height);
                    double byArea = Math.sqrt(pixelBudget / ((double) width * height));
                    double scale = Math.min(1d, Math.min(bySide, byArea));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    decoder.setTargetSize(Math.max(1, (int) Math.round(width * scale)),
                            Math.max(1, (int) Math.round(height * scale)));
                });
    }

    static PageImage preparePage(Bitmap image, boolean detect, BatchStore.Edit previous) {
        return preparePage(image, detect, previous, 0);
    }

    /**
     * Como {@link #preparePage(Bitmap, boolean, BatchStore.Edit)}, mas a
     * página nova (sem edição anterior) já nasce com o modelo de formato
     * pedido (código de recorte; 0 = Automático). Com edição anterior, o
     * formato dela é preservado e o parâmetro é ignorado.
     */
    static PageImage preparePage(Bitmap image, boolean detect, BatchStore.Edit previous, int format) {
        DetectedCrop detection = detect ? inspectCrop(image) : new DetectedCrop(null, true);
        float[] corners = detection.corners;
        BatchStore.Edit unfiltered = previous == null
                ? CropView.automaticEdit(corners, ScanFilters.ORIGINAL, format)
                : new BatchStore.Edit(previous.corners, previous.turns, ScanFilters.ORIGINAL,
                        previous.curve, previous.format, previous.edgeBends);
        // Prévia-base SEM filtro e SEM ajustes (1.54, auditado): o neutro
        // está correto aqui — esta é a base da qual adaptivePreview deriva
        // cada filtro com os ajustes da sessão; assar ajustes aqui os
        // aplicaria duas vezes nas miniaturas do editor.
        Bitmap preview = CropView.renderEdit(image, unfiltered, 480);
        Bitmap clean = preview.copy(Bitmap.Config.ARGB_8888, true);
        Bitmap mono = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.CLEAN.applyAdaptive(clean);
        ScanFilters.BLACK_WHITE.applyAdaptive(mono);
        Bitmap shadow = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.SHADOW.applyAdaptive(shadow);
        Bitmap pbDocument = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.PB_DOCUMENT.applyAdaptive(pbDocument);
        Bitmap colorido = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.COLORIDO.applyAdaptive(colorido);
        Bitmap advanced = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.REALCE_AVANCADO.applyAdaptive(advanced);
        Bitmap pbAdaptativo = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.PB_ADAPTATIVO.applyAdaptive(pbAdaptativo);
        Bitmap cinza = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.CINZA.applyAdaptive(cinza);
        Bitmap coloridoAdaptativo = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.COLORIDO_ADAPTATIVO.applyAdaptive(coloridoAdaptativo);
        Bitmap nitidez = preview.copy(Bitmap.Config.ARGB_8888, true);
        ScanFilters.NITIDEZ.applyAdaptive(nitidez);
        return new PageImage(image, corners, preview, clean, mono, shadow, pbDocument, colorido,
                advanced, pbAdaptativo, cinza, coloridoAdaptativo, nitidez, detection.reliable);
    }

    /** Resultado da detecção de recorte; visível no pacote para a MainActivity conferir a confiabilidade. */
    static final class DetectedCrop {
        final float[] corners;
        final boolean reliable;
        DetectedCrop(float[] corners, boolean reliable) {
            this.corners = corners;
            this.reliable = reliable;
        }

        /** Cópia independente: o cache (P10c) nunca entrega o array guardado, para nenhum
         * chamador poder deformar o resultado cacheado. */
        DetectedCrop copy() {
            return new DetectedCrop(corners == null ? null : corners.clone(), reliable);
        }
    }

    /**
     * Chave do cache de detecção (P10c): identifica a MESMA foto decodificada.
     * A origem é o arquivo-fonte do lote, que o BatchStore cria uma vez (cópia
     * com nome UUID) e nunca reescreve — só apaga quando a página sai do lote.
     * Comprimento e data de modificação entram na chave para que, mesmo que um
     * caminho fosse reutilizado com outro conteúdo, a entrada não valesse; as
     * dimensões da imagem decodificada entram porque a detecção depende da
     * amostragem (o mesmo arquivo decodificado com outro limite é outra entrada).
     */
    static final class CropKey {
        final String path;
        final long length;
        final long modified;
        final int width, height;

        CropKey(String path, long length, long modified, int width, int height) {
            this.path = path;
            this.length = length;
            this.modified = modified;
            this.width = width;
            this.height = height;
        }

        static CropKey of(java.io.File source, int width, int height) {
            return new CropKey(source.getAbsolutePath(), source.length(), source.lastModified(), width, height);
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof CropKey)) return false;
            CropKey key = (CropKey) other;
            return path.equals(key.path) && length == key.length && modified == key.modified
                    && width == key.width && height == key.height;
        }

        @Override public int hashCode() {
            int result = path.hashCode();
            result = 31 * result + Long.hashCode(length);
            result = 31 * result + Long.hashCode(modified);
            result = 31 * result + width;
            result = 31 * result + height;
            return result;
        }
    }

    /**
     * Cache da detecção final (P10c): guarda o resultado do inspectCrop por foto,
     * em vez de rodar a detecção final em cada readBatchPage. Só guarda cantos
     * (8 floats) + flag reliable — nunca Bitmaps — e tem no máximo
     * {@link #MAX_ENTRIES} entradas, com despejo LRU; quando o teto estoura, o
     * comportamento degrada para "detectar de novo", nunca para resultado errado.
     * Sincronizado porque readBatchPage roda nos executores de imagens (2 fios)
     * e no de PDF, em paralelo com a revisão.
     */
    static final class CropCache {
        static final int MAX_ENTRIES = 8;
        private final java.util.LinkedHashMap<CropKey, DetectedCrop> entries =
                new java.util.LinkedHashMap<CropKey, DetectedCrop>(16, .75f, true) {
                    @Override protected boolean removeEldestEntry(
                            java.util.Map.Entry<CropKey, DetectedCrop> eldest) {
                        return size() > MAX_ENTRIES;
                    }
                };

        synchronized DetectedCrop get(CropKey key) {
            DetectedCrop hit = entries.get(key);
            return hit == null ? null : hit.copy();
        }

        synchronized void put(CropKey key, DetectedCrop value) {
            if (value != null) entries.put(key, value.copy());
        }

        /**
         * Devolve o resultado cacheado, ou detecta uma vez e guarda. O fornecedor
         * roda com o cadeado do cache: duas renderizações da mesma foto em
         * paralelo detectam uma só vez, em vez de duas.
         */
        synchronized DetectedCrop getOrDetect(CropKey key,
                                              java.util.function.Supplier<DetectedCrop> detect) {
            DetectedCrop hit = entries.get(key);
            if (hit != null) return hit.copy();
            DetectedCrop fresh = detect.get();
            if (fresh != null) entries.put(key, fresh.copy());
            return fresh;
        }

        /** Esquece todas as entradas daquela origem (página removida do lote). */
        synchronized void invalidate(java.io.File source) {
            String path = source.getAbsolutePath();
            entries.keySet().removeIf(key -> key.path.equals(path));
        }

        synchronized void clear() { entries.clear(); }

        synchronized int size() { return entries.size(); }
    }

    /** Instância única do cache de detecção; vive enquanto o processo vive, como o lote em memória. */
    static final CropCache CROP_CACHE = new CropCache();

    /** Esquece o recorte cacheado desta origem; chamar quando a página sai do lote. */
    static void invalidateCropCache(java.io.File source) {
        if (source != null) CROP_CACHE.invalidate(source);
    }

    static float[] detectCorners(Bitmap image) {
        DetectedCrop result = inspectCrop(image);
        return result.reliable ? result.corners : null;
    }

    /**
     * Detecção com cache por foto (P10c): a segunda renderização da mesma foto
     * decodificada com as mesmas dimensões reaproveita os cantos, sem rodar a
     * detecção de novo. O cache é da DETECÇÃO, não do Edit: trocar filtro,
     * reordenar, editar bordas ou restaurar o automático não invalida — a
     * foto-fonte é a mesma. A invalidação vive na MainActivity, nos pontos em
     * que a página sai do lote (ver updateBatch e a exclusão do documento).
     */
    static DetectedCrop inspectCropCached(java.io.File source, Bitmap image) {
        return CROP_CACHE.getOrDetect(CropKey.of(source, image.getWidth(), image.getHeight()),
                () -> inspectCrop(image));
    }

    static DetectedCrop inspectCrop(Bitmap image) {
        // P5-final (multi-escala): o caminho feliz continua a 480 px; só quando
        // a passada a 480 px não acha contorno nenhum é que se tenta a 720 px
        // no lado maior, antes de desistir — o custo da segunda passada só
        // existe na falha. O refinamento (1400 px) e o flag reliable não mudam.
        ScaledDetection detection = detectAtScale(image, 480);
        if (detection.contour == null && Math.max(image.getWidth(), image.getHeight()) > 480) {
            detection = detectAtScale(image, 720);
        }
        if (detection.contour == null) return new DetectedCrop(null, false);
        boolean reliable = DocumentEdges.supportedCrop(
                detection.pixels, detection.width, detection.height, detection.contour);
        return new DetectedCrop(refineCorners(image, detection.contour), reliable);
    }

    /** Detecção numa escala: a imagem reduzida, os pixels dela e o contorno achado (ou nulo). */
    private static final class ScaledDetection {
        final DocumentEdges.PhotoContour contour;
        final int[] pixels;
        final int width, height;

        ScaledDetection(DocumentEdges.PhotoContour contour, int[] pixels, int width, int height) {
            this.contour = contour;
            this.pixels = pixels;
            this.width = width;
            this.height = height;
        }
    }

    private static ScaledDetection detectAtScale(Bitmap image, int longest) {
        float scale = Math.min(1, longest / (float) Math.max(image.getWidth(), image.getHeight()));
        int width = Math.max(1, Math.round(image.getWidth() * scale));
        int height = Math.max(1, Math.round(image.getHeight() * scale));
        Bitmap small = Bitmap.createScaledBitmap(image, width, height, true);
        int[] pixels = new int[width * height];
        small.getPixels(pixels, 0, width, 0, 0, width, height);
        if (small != image) small.recycle();
        // 1.60: a mesma pista de cor do ao vivo, no recorte final — só vale
        // quando um documento com cor conhecida está selecionado.
        ColorHint.HueRange range = ColorHint.rangeFor(Settings.realSizeSelected(), Settings.realSizeDoc());
        ColorHint hint = range == null ? null : ColorHint.fromRgb(pixels, width, height, range);
        return new ScaledDetection(DocumentEdges.detectPhoto(pixels, width, height, hint), pixels, width, height);
    }

    /** A detecção da foto roda em ~480 px; aqui os cantos são ajustados em ~1400 px, com precisão de subpixel. */
    private static float[] refineCorners(Bitmap image, DocumentEdges.PhotoContour contour) {
        float[] corners = contour.points;
        int longest = Math.max(image.getWidth(), image.getHeight());
        if (longest < 500) return corners;
        float scale = Math.min(1, 1400f / longest);
        int width = Math.max(1, Math.round(image.getWidth() * scale));
        int height = Math.max(1, Math.round(image.getHeight() * scale));
        Bitmap fine = Bitmap.createScaledBitmap(image, width, height, true);
        int[] pixels = new int[width * height];
        fine.getPixels(pixels, 0, width, 0, 0, width, height);
        if (fine != image) fine.recycle();
        int[] luma = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            luma[i] = DocumentEdges.edgeSignal(pixels[i], contour.chromatic);
        }
        try {
            return CornerRefiner.refine(luma, width, height, corners);
        } catch (RuntimeException exception) {
            return corners;
        }
    }

    static final class PageImage {
        final Bitmap image, preview, clean, mono, shadow, pbDocument, colorido, advanced,
                pbAdaptativo, cinza, coloridoAdaptativo, nitidez;
        final float[] corners;
        final boolean reliable;
        PageImage(Bitmap image, float[] corners, Bitmap preview, Bitmap clean, Bitmap mono, Bitmap shadow,
                  Bitmap pbDocument, Bitmap colorido, Bitmap advanced, Bitmap pbAdaptativo,
                  Bitmap cinza, Bitmap coloridoAdaptativo, Bitmap nitidez, boolean reliable) {
            this.image = image;
            this.corners = corners;
            this.preview = preview;
            this.clean = clean;
            this.mono = mono;
            this.reliable = reliable;
            this.shadow = shadow;
            this.pbDocument = pbDocument;
            this.colorido = colorido;
            this.advanced = advanced;
            this.pbAdaptativo = pbAdaptativo;
            this.cinza = cinza;
            this.coloridoAdaptativo = coloridoAdaptativo;
            this.nitidez = nitidez;
        }

        Bitmap adaptivePreview(ScanFilters filter) {
            return adaptivePreview(filter, 50, 50, 50);
        }

        /**
         * Prévia com filtro e ajustes do painel (Brilho / Contraste /
         * Detalhe, 50 = neutro). Com 50/50/50 vale a prévia cacheada do
         * filtro (ou nulo, quando o filtro é aplicado no desenho pelo
         * chamador); com ajustes diferentes, a prévia é renderizada na
         * hora a partir da prévia base (não da foto inteira) — a cópia
         * devolvida é nova a cada chamada e o chamador é dono dela.
         *
         * A ordem é sempre filtro e depois ajustes (1.53): nos filtros
         * adaptativos, o filtro e os ajustes rodam juntos na cópia da
         * prévia base; nos filtros de matriz, a matriz é assada na cópia
         * antes dos ajustes, porque no desenho da miniatura ela seria
         * aplicada pelo ImageView depois — e ajuste depois da matriz é o
         * comportamento certo. No Original, só os ajustes rodam.
         */
        Bitmap adaptivePreview(ScanFilters filter, int brightness, int contrast, int detail) {
            boolean neutral = brightness == 50 && contrast == 50 && detail == 50;
            if (filter == ScanFilters.CLEAN) return neutral ? clean : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.BLACK_WHITE) return neutral ? mono : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.SHADOW) return neutral ? shadow : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.PB_DOCUMENT) return neutral ? pbDocument : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.COLORIDO) return neutral ? colorido : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.REALCE_AVANCADO) return neutral ? advanced : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.PB_ADAPTATIVO) return neutral ? pbAdaptativo : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.CINZA) return neutral ? cinza : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.COLORIDO_ADAPTATIVO) return neutral ? coloridoAdaptativo : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.NITIDEZ) return neutral ? nitidez : renderAdjusted(filter, brightness, contrast, detail);
            if (filter == ScanFilters.ORIGINAL) return neutral ? null : renderAdjusted(filter, brightness, contrast, detail);
            // Filtros de matriz: com ajustes neutros o chamador aplica a
            // matriz no desenho (setColorFilter); com ajustes, a matriz é
            // assada na cópia antes dos ajustes.
            return neutral ? null : renderAdjusted(filter, brightness, contrast, detail);
        }

        /**
         * Cópia nova da prévia base com filtro e ajustes (1.53): nos
         * filtros de matriz, a matriz é assada na cópia antes de
         * {@link ScanFilters#applyAdaptive(Bitmap, int, int, int)}; nos
         * adaptativos e no Original, só o applyAdaptive roda (filtro +
         * ajustes, ou só ajustes). O chamador é dono da cópia.
         */
        private Bitmap renderAdjusted(ScanFilters filter, int brightness, int contrast, int detail) {
            Bitmap rendered = preview.copy(Bitmap.Config.ARGB_8888, true);
            if (filter.colorFilter() != null) {
                Canvas canvas = new Canvas(rendered);
                Paint paint = new Paint();
                paint.setColorFilter(filter.colorFilter());
                canvas.drawBitmap(preview, 0, 0, paint);
            }
            filter.applyAdaptive(rendered, brightness, contrast, detail);
            return rendered;
        }
    }
}
