package br.folha.scanner;

import android.graphics.Bitmap;
import com.tom_roush.pdfbox.cos.COSName;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

final class ScanPdf {
    private ScanPdf() {}

    /** Ajuste da imagem na folha: preenche sem deformar (recorta o excedente), mantém inteira ou coloca no tamanho real do documento. */
    static final int FIT_FILL = 0;
    static final int FIT_CONTAIN = 1;
    /** "Tamanho real" (1.57): a imagem vai para a folha no tamanho real do documento (RealSizeDoc), centralizada, sem ampliar nem cortar. */
    static final int FIT_REAL_SIZE = 2;

    interface PageSource {
        Bitmap load(int index) throws IOException;

        /**
         * Código do formato de recorte da página (DocumentFormat); 0 usa a
         * folha global das configurações. O padrão é 0: fontes que não sabem
         * o modelo da página geram o PDF inteiro na folha global.
         */
        default int format(int index) { return 0; }
    }

    static final class Options {
        final DocumentFormat sheetFormat;
        final PDRectangle sheet;
        /** Folha A4; mantido para compatibilidade (não diz mais como a imagem é ajustada). */
        final boolean a4;
        /** Ajuste da imagem na folha (FIT_FILL, FIT_CONTAIN ou FIT_REAL_SIZE); vale para todos os formatos. */
        final int imageFit;
        /** Tipo de documento do modo "Tamanho real" e as medidas próprias, em milímetros. */
        final RealSizeDoc realSizeDoc;
        final double realSizeManualWidthMm, realSizeManualHeightMm;
        /** Tamanho do conteúdo na folha quando é um papel (1.59, aba "Tamanhos"). */
        final DocumentFormat sizePaper;
        final int quality = Settings.pdfQuality();
        final int limit = Settings.exportLimitPixels();
        final ScanFilters filter = Settings.defaultFilter();

        Options() {
            this(effectiveSheet(Settings.realSizeSelected(),
                            DocumentFormat.forPageIndex(Settings.pageIndex())),
                    effectiveFit(Settings.realSizeSelected(), Settings.imageFitIndex()));
        }

        /** Opções com a folha pedida, sem ler as configurações (usado nos testes). */
        Options(DocumentFormat sheetFormat) { this(sheetFormat, Settings.imageFitIndex()); }

        /** Opções com a folha e o ajuste pedidos, sem ler as configurações (usado nos testes). */
        Options(DocumentFormat sheetFormat, int imageFit) {
            this(sheetFormat, imageFit, Settings.realSizeDoc(), Settings.realSizeManualWidthMm(),
                    Settings.realSizeManualHeightMm());
        }

        /** Opções com a folha, o ajuste e o documento do modo "Tamanho real". */
        Options(DocumentFormat sheetFormat, int imageFit, RealSizeDoc realSizeDoc,
                double realSizeManualWidthMm, double realSizeManualHeightMm) {
            this(sheetFormat, imageFit, realSizeDoc, realSizeManualWidthMm, realSizeManualHeightMm,
                    Settings.sizePaper());
        }

        /** Opções com a folha, o ajuste, o documento e o tamanho (1.59). */
        Options(DocumentFormat sheetFormat, int imageFit, RealSizeDoc realSizeDoc,
                double realSizeManualWidthMm, double realSizeManualHeightMm, DocumentFormat sizePaper) {
            DocumentFormat format = sheetFormat == null ? DocumentFormat.A4 : sheetFormat;
            this.sheetFormat = format;
            this.sheet = new PDRectangle(format.sheetWidthPt(), format.sheetHeightPt());
            this.a4 = format == DocumentFormat.A4;
            this.imageFit = normalizeFit(imageFit);
            this.realSizeDoc = realSizeDoc == null ? RealSizeDoc.CIN_CARTAO : realSizeDoc;
            this.realSizeManualWidthMm = realSizeManualWidthMm;
            this.realSizeManualHeightMm = realSizeManualHeightMm;
            this.sizePaper = sizePaper == null ? DocumentFormat.A4 : sizePaper;
        }

        /** Ajuste válido; qualquer outro valor volta para "Preencher folha". */
        static int normalizeFit(int fit) {
            return fit == FIT_CONTAIN || fit == FIT_REAL_SIZE ? fit : FIT_FILL;
        }

        /**
         * Folha efetiva do PDF: a folha é sempre o papel escolhido (1.58:
         * antes, com um documento selecionado, a folha era sempre A4 e o
         * papel escolhido era ignorado); A4 só quando não há papel (null).
         * Não existe papel "Automático" no seletor de formato — o papel é
         * sempre um dos oito formatos; o Automático só existe como código
         * de recorte da página (0) e o modo "Tamanho real" ignora o recorte
         * de propósito, para frente e verso irem para a mesma folha.
         * O parâmetro documentSelected fica só pela assinatura (e pelos
         * testes): a folha não depende mais dele.
         */
        static DocumentFormat effectiveSheet(boolean documentSelected, DocumentFormat paper) {
            return paper == null ? DocumentFormat.A4 : paper;
        }

        /**
         * Ajuste efetivo do PDF: com um documento selecionado, o ajuste é o
         * tamanho real; senão, o ajuste escolhido (Preencher ou Manter).
         */
        static int effectiveFit(boolean documentSelected, int fit) {
            return documentSelected ? FIT_REAL_SIZE : normalizeFit(fit);
        }

        /** Tag do documento do modo "Tamanho real" para o nome do PDF em cache. */
        String realSizeCacheTag() {
            if (realSizeDoc == RealSizeDoc.MANUAL) {
                double[] size = RealSizeDoc.sizeMm(realSizeDoc, realSizeManualWidthMm, realSizeManualHeightMm);
                return RealSizeDoc.manualCacheTag(size[0], size[1]);
            }
            return realSizeDoc.cacheTag();
        }

        String cacheName(long updated) {
            String fitTag = imageFit == FIT_CONTAIN ? "contain"
                    : imageFit == FIT_REAL_SIZE ? "real-" + realSizeCacheTag() : "fill";
            // O tamanho entra no nome (1.59): sem ele, trocar o tamanho
            // reaproveitaria o PDF em cache com o tamanho antigo.
            String sizeTag = imageFit == FIT_REAL_SIZE ? "" : "-size-" + sizePaper.cacheTag();
            return "scan-v4-" + updated + "-" + sheetFormat.cacheTag() + "-"
                    + limit + "-" + quality + "-" + filter.name() + "-"
                    + fitTag + sizeTag + ".pdf";
        }
    }

    /** Folha orientada conforme a imagem: paisagem usa a folha deitada. Retorna [largura, altura]. */
    static float[] sheetSize(int imageWidth, int imageHeight, float sheetWidth, float sheetHeight) {
        boolean landscape = imageWidth > imageHeight;
        return landscape ? new float[] { sheetHeight, sheetWidth } : new float[] { sheetWidth, sheetHeight };
    }

    /**
     * Folha da página: o modelo do recorte dela, ou a folha global quando a
     * página não tem modelo (formato Automático ou código inválido).
     */
    static DocumentFormat pageSheetFormat(Options options, int cropFormat) {
        DocumentFormat page = DocumentFormat.forCropFormat(cropFormat);
        return page == null ? options.sheetFormat : page;
    }

    /**
     * Retângulo [x, y, largura, altura] da imagem dentro da folha, sem deformar
     * (a proporção largura/altura do retângulo é sempre a da imagem).
     *
     * <ul>
     *   <li>{@link #FIT_FILL} ("Preencher folha"): escala = max(largura da folha / largura da
     *   imagem, altura da folha / altura da imagem); a imagem é centralizada e cobre a folha
     *   inteira, sem faixas brancas. O retângulo fica maior que a folha no lado que sobra:
     *   o excedente sai da página (x ou y negativo) e é recortado pelo PDF — é o mesmo
     *   cálculo que a prévia ({@link ImageFitPreview}) usa para desenhar a área recortada.</li>
     *   <li>{@link #FIT_CONTAIN} ("Manter imagem inteira"): escala = min((largura da folha - 32 pt)
     *   / largura da imagem, (altura da folha - 32 pt) / altura da imagem); a imagem inteira
     *   cabe na folha, centralizada com 16 pt de margem no lado limitante — o comportamento
     *   que os formatos que não eram A4 já tinham.</li>
     * </ul>
     *
     * O modo vale para todos os formatos de folha, não só para o A4. Antes, o A4 esticava
     * a imagem para [0, 0, largura, altura] e deformava; agora nenhum modo deforma.
     * O modo "Tamanho real" ({@link #FIT_REAL_SIZE}) não passa por aqui: o tamanho vem
     * das medidas do documento, em {@link #realSizeRect(int, int, double, double, float, float)}.
     */
    static float[] placeImage(int imageWidth, int imageHeight, float width, float height, int fit) {
        if (imageWidth <= 0 || imageHeight <= 0 || width <= 0 || height <= 0) {
            return new float[] { 0, 0, width, height };
        }
        if (fit == FIT_CONTAIN) {
            float scale = Math.min((width - 32f) / imageWidth, (height - 32f) / imageHeight);
            float placedWidth = imageWidth * scale, placedHeight = imageHeight * scale;
            return new float[] { (width - placedWidth) / 2, (height - placedHeight) / 2, placedWidth, placedHeight };
        }
        float scale = Math.max(width / imageWidth, height / imageHeight);
        float placedWidth = imageWidth * scale, placedHeight = imageHeight * scale;
        return new float[] { (width - placedWidth) / 2, (height - placedHeight) / 2, placedWidth, placedHeight };
    }

    /**
     * Compatibilidade: o parâmetro antigo {@code a4} dizia só se a folha era A4
     * (verdadeiro esticava a imagem; falso continha com margem). Agora o A4
     * usa o mesmo ajuste dos demais formatos: A4 vira "Preencher folha" e os
     * outros, "Manter imagem inteira" — sem deformar em nenhum dos dois.
     */
    static float[] placeImage(int imageWidth, int imageHeight, float width, float height, boolean a4) {
        return placeImage(imageWidth, imageHeight, width, height, a4 ? FIT_FILL : FIT_CONTAIN);
    }

    /**
     * Tamanho em pontos do documento no modo "Tamanho real", já limitado à
     * folha: a largura/altura em mm vira pt (1 mm = 72/25,4 pt) e, se o
     * documento for maior que a folha em algum lado, encolhe
     * proporcionalmente até caber — nunca corta. A orientação segue a
     * imagem: foto em retrato coloca o documento em pé (lados trocados).
     * Retorna [largura, altura] em pt. Medidas inválidas voltam para a
     * CIN Nacional — cartão.
     */
    static float[] realSizeSize(int imageWidth, int imageHeight, double docWidthMm, double docHeightMm,
                                float sheetWidth, float sheetHeight) {
        if (!(docWidthMm > 0) || !(docHeightMm > 0)) {
            docWidthMm = RealSizeDoc.CIN_CARTAO.widthMm();
            docHeightMm = RealSizeDoc.CIN_CARTAO.heightMm();
        }
        double widthMm = docWidthMm, heightMm = docHeightMm;
        if (imageHeight > imageWidth) {
            double tmp = widthMm;
            widthMm = heightMm;
            heightMm = tmp;
        }
        float width = (float) (widthMm * RealSizeDoc.MM_TO_PT);
        float height = (float) (heightMm * RealSizeDoc.MM_TO_PT);
        if (width > sheetWidth || height > sheetHeight) {
            float scale = Math.min(sheetWidth / width, sheetHeight / height);
            width *= scale;
            height *= scale;
        }
        return new float[] { width, height };
    }

    /**
     * Retângulo [x, y, largura, altura] do documento no modo "Tamanho
     * real": o documento no tamanho exato, centralizado na folha. O modo
     * não passa por {@link #placeImage}: o tamanho vem das medidas do
     * documento ({@link RealSizeDoc}), não dos pixels da foto.
     */
    static float[] realSizeRect(int imageWidth, int imageHeight, double docWidthMm, double docHeightMm,
                                float sheetWidth, float sheetHeight) {
        float[] size = realSizeSize(imageWidth, imageHeight, docWidthMm, docHeightMm, sheetWidth, sheetHeight);
        return new float[] { (sheetWidth - size[0]) / 2, (sheetHeight - size[1]) / 2, size[0], size[1] };
    }

    /**
     * Retângulos de 2 páginas no tamanho real na mesma folha (frente e
     * verso do RG): empilhados na vertical, centralizados, com 10 mm entre
     * eles. Null quando as duas juntas não cabem na altura da folha — aí
     * cada página vai numa folha, no tamanho real.
     */
    static float[][] realSizePairRects(int imageWidth0, int imageHeight0, int imageWidth1, int imageHeight1,
                                       double docWidthMm, double docHeightMm, float sheetWidth, float sheetHeight) {
        float[] first = realSizeSize(imageWidth0, imageHeight0, docWidthMm, docHeightMm, sheetWidth, sheetHeight);
        float[] second = realSizeSize(imageWidth1, imageHeight1, docWidthMm, docHeightMm, sheetWidth, sheetHeight);
        float gap = (float) RealSizeDoc.mmToPt(RealSizeDoc.PAIR_GAP_MM);
        float totalHeight = first[1] + gap + second[1];
        if (totalHeight > sheetHeight) return null;
        float top = (sheetHeight - totalHeight) / 2;
        return new float[][] {
            { (sheetWidth - first[0]) / 2, top, first[0], first[1] },
            { (sheetWidth - second[0]) / 2, top + first[1] + gap, second[0], second[1] },
        };
    }

    /**
     * Tamanho [largura, altura] da caixa do conteúdo em pt (1.59): as
     * medidas em mm, orientadas pela foto (o lado maior segue o lado maior
     * da foto, como a folha em {@link #sheetSize}) e limitadas à folha — se
     * a caixa for maior que a folha em algum lado, encolhe
     * proporcionalmente até caber, sem cortar.
     */
    static float[] contentBoxSize(int imageWidth, int imageHeight, double boxWidthMm, double boxHeightMm,
                                  float sheetWidth, float sheetHeight) {
        double longSide = Math.max(boxWidthMm, boxHeightMm);
        double shortSide = Math.min(boxWidthMm, boxHeightMm);
        double widthMm = imageWidth > imageHeight ? longSide : shortSide;
        double heightMm = imageWidth > imageHeight ? shortSide : longSide;
        float width = (float) (widthMm * RealSizeDoc.MM_TO_PT);
        float height = (float) (heightMm * RealSizeDoc.MM_TO_PT);
        if (width > sheetWidth || height > sheetHeight) {
            float scale = Math.min(sheetWidth / width, sheetHeight / height);
            width *= scale;
            height *= scale;
        }
        return new float[] { width, height };
    }

    /**
     * Retângulo [x, y, largura, altura] da caixa do conteúdo na folha
     * (1.59): a caixa no tamanho dado, centralizada na folha.
     */
    static float[] contentBoxRect(int imageWidth, int imageHeight, double boxWidthMm, double boxHeightMm,
                                  float sheetWidth, float sheetHeight) {
        float[] size = contentBoxSize(imageWidth, imageHeight, boxWidthMm, boxHeightMm, sheetWidth, sheetHeight);
        return new float[] { (sheetWidth - size[0]) / 2, (sheetHeight - size[1]) / 2, size[0], size[1] };
    }

    /**
     * Retângulo da caixa a partir do tamanho escolhido na aba "Tamanhos"
     * (1.59): quando o tamanho é o próprio papel, a caixa é a folha
     * inteira — os modos de ajuste se comportam exatamente como antes;
     * senão, a caixa tem o tamanho do papel escolhido, centralizada na
     * folha e limitada por ela.
     */
    static float[] contentBoxRect(int imageWidth, int imageHeight, DocumentFormat sizePaper,
                                  DocumentFormat sheetFormat, float sheetWidth, float sheetHeight) {
        if (sizePaper != null && sizePaper == sheetFormat) {
            return new float[] { 0, 0, sheetWidth, sheetHeight };
        }
        DocumentFormat size = sizePaper == null ? DocumentFormat.A4 : sizePaper;
        return contentBoxRect(imageWidth, imageHeight, size.widthMm(), size.heightMm(), sheetWidth, sheetHeight);
    }

    /** Página carregada para o PDF: a imagem já dentro do documento e as dimensões. */
    private static final class LoadedPage {
        final PDImageXObject image;
        final int width, height;

        LoadedPage(PDImageXObject image, int width, int height) {
            this.image = image;
            this.width = width;
            this.height = height;
        }
    }

    /**
     * Bitmap → JPEG temporário → imagem do PDF. O JPEG vai para um arquivo
     * temporário e entra no PDF por streaming (PDImageXObject copia o
     * stream para o COSStream), em vez de passar por ByteArrayOutputStream
     * + toByteArray(): antes, os bytes do JPEG ficavam até 3x na memória
     * (buffer, cópia do toByteArray e o stream do PDFBox); agora ficam 0x
     * na heap — só o arquivo temporário, apagado ao fim. O Bitmap é
     * reciclado e o temporário apagado na saída — a imagem já está copiada
     * para dentro do documento. JPEGFactory.createFromStream não serviria:
     * verificado com javap, ele chama IOUtils.toByteArray e carrega tudo
     * na memória do mesmo jeito. As dimensões vêm do Bitmap, que é
     * exatamente o que o JPEG comprimido dele contém.
     */
    private static PDImageXObject toImage(PDDocument document, File cache, Bitmap bitmap, int quality)
            throws IOException {
        File jpeg = File.createTempFile("page-", ".jpg", cache);
        try {
            try (OutputStream jpegOut = new FileOutputStream(jpeg)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, jpegOut)) {
                    throw new IOException("Falha ao gravar a imagem da página");
                }
            }
            try (InputStream jpegIn = new FileInputStream(jpeg)) {
                return new PDImageXObject(document, jpegIn, COSName.DCT_DECODE,
                        bitmap.getWidth(), bitmap.getHeight(), 8, PDDeviceRGB.INSTANCE);
            }
        } finally {
            bitmap.recycle();
            jpeg.delete();
        }
    }

    /** Carrega uma página (Bitmap → imagem do PDF) com as dimensões dela. */
    private static LoadedPage loadPage(PDDocument document, File cache, PageSource source, int index, int quality)
            throws IOException {
        Bitmap bitmap = source.load(index);
        if (bitmap == null) throw new IOException("Página inválida");
        PDImageXObject image = toImage(document, cache, bitmap, quality);
        return new LoadedPage(image, image.getWidth(), image.getHeight());
    }

    /**
     * Frente e verso no tamanho real na mesma folha (lote com exatamente
     * 2 páginas no modo "Tamanho real"). Devolve true quando desenhou as
     * duas numa só folha; false quando não cabem juntas — aí o chamador
     * gera uma página por folha, no tamanho real. As duas usam a folha da
     * primeira página (o modelo de recorte dela, ou a folha global).
     */
    private static boolean writePairPage(PDDocument document, File cache, Options options, PageSource source)
            throws IOException {
        Bitmap firstBitmap = source.load(0);
        if (firstBitmap == null) throw new IOException("Página inválida");
        Bitmap secondBitmap;
        try {
            secondBitmap = source.load(1);
        } catch (IOException | RuntimeException failed) {
            firstBitmap.recycle();
            throw failed;
        }
        if (secondBitmap == null) {
            firstBitmap.recycle();
            throw new IOException("Página inválida");
        }
        double[] size = RealSizeDoc.sizeMm(options.realSizeDoc, options.realSizeManualWidthMm,
                options.realSizeManualHeightMm);
        // No modo "Tamanho real" a folha é a da opção (o papel escolhido,
        // 1.58: antes era sempre A4): o modelo de recorte da página não
        // muda a folha, para frente e verso irem para a mesma folha.
        PDRectangle rect = options.sheet;
        float[] sheet = sheetSize(firstBitmap.getWidth(), firstBitmap.getHeight(), rect.getWidth(), rect.getHeight());
        float[][] pair = realSizePairRects(firstBitmap.getWidth(), firstBitmap.getHeight(),
                secondBitmap.getWidth(), secondBitmap.getHeight(), size[0], size[1], sheet[0], sheet[1]);
        if (pair == null) {
            firstBitmap.recycle();
            secondBitmap.recycle();
            return false;
        }
        PDImageXObject first;
        try {
            first = toImage(document, cache, firstBitmap, options.quality);
        } catch (IOException | RuntimeException failed) {
            secondBitmap.recycle();
            throw failed;
        }
        PDImageXObject second = toImage(document, cache, secondBitmap, options.quality);
        PDPage page = new PDPage(new PDRectangle(sheet[0], sheet[1]));
        document.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
            content.drawImage(first, pair[0][0], pair[0][1], pair[0][2], pair[0][3]);
            content.drawImage(second, pair[1][0], pair[1][1], pair[1][2], pair[1][3]);
        }
        return true;
    }

    static void write(OutputStream output, File cache, Options options, int count, PageSource source)
            throws IOException {
        MemoryUsageSetting memory = MemoryUsageSetting.setupMixed(8L * 1024 * 1024).setTempDir(cache);
        try (PDDocument document = new PDDocument(memory)) {
            double[] realSize = RealSizeDoc.sizeMm(options.realSizeDoc, options.realSizeManualWidthMm,
                    options.realSizeManualHeightMm);
            boolean pairDone = false;
            if (options.imageFit == FIT_REAL_SIZE && count == 2) {
                pairDone = writePairPage(document, cache, options, source);
            }
            if (!pairDone) {
                for (int index = 0; index < count; index++) {
                    LoadedPage loaded = loadPage(document, cache, source, index, options.quality);
                    // No modo "Tamanho real" a folha é a da opção (o papel
                    // escolhido): o modelo de recorte da página não muda a
                    // folha do documento.
                    DocumentFormat pageSheet = options.imageFit == FIT_REAL_SIZE ? options.sheetFormat
                            : pageSheetFormat(options, source.format(index));
                    PDRectangle rect = pageSheet == options.sheetFormat ? options.sheet
                            : new PDRectangle(pageSheet.sheetWidthPt(), pageSheet.sheetHeightPt());
                    float[] sheet = sheetSize(loaded.width, loaded.height, rect.getWidth(), rect.getHeight());
                    float width = sheet[0], height = sheet[1];
                    PDPage page = new PDPage(new PDRectangle(width, height));
                    document.addPage(page);
                    try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                        if (options.imageFit == FIT_REAL_SIZE) {
                            float[] placed = realSizeRect(loaded.width, loaded.height,
                                    realSize[0], realSize[1], width, height);
                            content.drawImage(loaded.image, placed[0], placed[1], placed[2], placed[3]);
                        } else {
                            // 1.59: a imagem vai para a caixa do tamanho
                            // escolhido na aba "Tamanhos" — a folha inteira
                            // quando o tamanho é o próprio papel, ou a caixa
                            // daquele tamanho, centralizada na folha. O
                            // recorte limita o desenho à caixa: em "Preencher
                            // folha" a imagem cobre a caixa e o excedente
                            // sai da caixa, sem invadir a folha.
                            float[] box = contentBoxRect(loaded.width, loaded.height, options.sizePaper,
                                    options.sheetFormat, width, height);
                            float[] placed = placeImage(loaded.width, loaded.height,
                                    box[2], box[3], options.imageFit);
                            placed[0] += box[0];
                            placed[1] += box[1];
                            content.saveGraphicsState();
                            content.addRect(box[0], box[1], box[2], box[3]);
                            content.clip();
                            content.drawImage(loaded.image, placed[0], placed[1], placed[2], placed[3]);
                            content.restoreGraphicsState();
                        }
                    }
                }
            }
            document.save(output);
        }
    }
}
