package br.folha.scanner;

import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility;
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.PDResources;
import com.tom_roush.pdfbox.cos.COSDictionary;
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission;
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font;
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import com.tom_roush.pdfbox.cos.COSName;
import com.tom_roush.pdfbox.pdmodel.graphics.PDXObject;
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject;
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory;
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject;
import java.io.File;
import java.io.InputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import android.content.Context;
import android.graphics.Bitmap;
import com.googlecode.tesseract.android.TessBaseAPI;
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode;
import com.tom_roush.pdfbox.util.Matrix;

final class PdfTools {
    private static final String TEXT_FONT = "com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    private PdfTools() {}

    private static MemoryUsageSetting memory(File destination) {
        return MemoryUsageSetting.setupMixed(16L * 1024 * 1024).setTempDir(destination.getParentFile());
    }

    static void merge(List<File> sources, File destination) throws IOException {
        PDFMergerUtility utility = new PDFMergerUtility();
        for (File source : sources) utility.addSource(source);
        utility.setDestinationFileName(destination.getAbsolutePath());
        utility.mergeDocuments(memory(destination));
    }

    static void extract(File source, int first, int last, File destination) throws IOException {
        if (first < 1 || last < first) throw new IOException("Intervalo de páginas inválido");
        extractSelected(source, java.util.stream.IntStream.range(first - 1, last).toArray(), destination);
    }

    static void extractSelected(File source, int[] indices, File destination) throws IOException {
        try (PDDocument input = PDDocument.load(source, memory(destination));
                PDDocument output = new PDDocument(memory(destination))) {
            PDFCloneUtility cloner = new PDFCloneUtility(output);
            for (int index : indices) {
                if (index < 0 || index >= input.getNumberOfPages()) throw new IOException("Página inválida");
                PDPage original = input.getPage(index);
                PDPage page = output.importPage(original);
                if (original.getResources() != null) {
                    page.setResources(new PDResources((COSDictionary) cloner.cloneForNewDocument(original.getResources())));
                }
            }
            output.save(destination);
        }
    }

    static int pageCount(File source) throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(source))) {
            return document.getNumberOfPages();
        }
    }

    /** Verdadeiro quando a página tem camada de texto embutida (1.55, E12). */
    static boolean pageHasText(File source, int index) throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(source))) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(index + 1);
            stripper.setEndPage(index + 1);
            return !stripper.getText(document).trim().isEmpty();
        }
    }

    /** Replaces just the edited page in a separate working PDF. */
    static void replacePage(File source, int index, Bitmap edited, int quality, File destination)
            throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(destination))) {
            PDPage page = document.getPage(index);
            PDRectangle original = page.getCropBox();
            float shortSide = Math.min(original.getWidth(), original.getHeight());
            float longSide = Math.max(original.getWidth(), original.getHeight());
            boolean landscape = edited.getWidth() > edited.getHeight();
            float width = landscape ? longSide : shortSide;
            float height = landscape ? shortSide : longSide;
            try (java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream()) {
                if (!edited.compress(Bitmap.CompressFormat.JPEG, quality, jpeg)) {
                    throw new IOException("Não foi possível gerar a imagem da página");
                }
                PDImageXObject image = JPEGFactory.createFromByteArray(document, jpeg.toByteArray());
                PDRectangle sheet = new PDRectangle(width, height);
                page.setRotation(0);
                page.setMediaBox(sheet);
                page.setCropBox(sheet);
                page.setBleedBox(sheet);
                page.setTrimBox(sheet);
                page.setArtBox(sheet);
                page.setResources(new PDResources());
                page.setAnnotations(java.util.Collections.emptyList());
                float scale = Math.min(width / image.getWidth(), height / image.getHeight());
                float w = image.getWidth() * scale, h = image.getHeight() * scale;
                try (PDPageContentStream content = new PDPageContentStream(document, page,
                        PDPageContentStream.AppendMode.OVERWRITE, true)) {
                    content.drawImage(image, (width - w) / 2, (height - h) / 2, w, h);
                }
                document.save(destination);
            }
        }
    }

    static void rotatePage(File source, int index, File destination) throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(destination))) {
            PDPage page = document.getPage(index);
            page.setRotation(Math.floorMod(page.getRotation() + 90, 360));
            document.save(destination);
        }
    }

    /**
     * Primeiro caractere do texto que a fonte da marca d'água não cobre,
     * ou null quando todos são suportados (1.55, E11): antes, emoji e CJK
     * estouravam dentro da geração com o erro genérico "Não foi possível
     * gerar o arquivo.", sem dizer qual caractere. A checagem usa a mesma
     * fonte do watermark (LiberationSans) e o mesmo teste de
     * {@link #supportedText(PDType0Font, String)}.
     */
    static String firstUnsupportedWatermarkChar(String label, InputStream fontData) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDType0Font font = PDType0Font.load(document, fontData);
            for (int offset = 0; offset < label.length();) {
                int code = label.codePointAt(offset);
                offset += Character.charCount(code);
                String character = new String(Character.toChars(code));
                try {
                    font.encode(Character.isWhitespace(code) ? " " : character);
                } catch (IllegalArgumentException unsupported) {
                    return character;
                }
            }
        }
        return null;
    }

    static void watermark(File source, String label, InputStream fontData, File destination) throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(destination))) {
            PDType0Font font = PDType0Font.load(document, fontData);
            PDExtendedGraphicsState opacity = new PDExtendedGraphicsState();
            opacity.setNonStrokingAlphaConstant(.21f);
            float widthAtOnePoint = font.getStringWidth(label) / 1000;
            for (PDPage page : document.getPages()) {
                PDRectangle box = page.getCropBox();
                float size = Math.min(64, Math.min(box.getHeight() * .2f, box.getWidth() * .76f / widthAtOnePoint));
                try (PDPageContentStream writer = new PDPageContentStream(document, page,
                        PDPageContentStream.AppendMode.APPEND, true, true)) {
                    writer.setGraphicsStateParameters(opacity);
                    writer.setNonStrokingColor(28, 71, 57);
                    writer.beginText();
                    writer.setFont(font, size);
                    writer.newLineAtOffset(box.getLowerLeftX() + (box.getWidth() - widthAtOnePoint * size) / 2,
                            box.getLowerLeftY() + (box.getHeight() - size) / 2);
                    writer.showText(label);
                    writer.endText();
                }
            }
            document.save(destination);
        }
    }

    static void ink(File source, int index, List<List<float[]>> strokes, File destination) throws IOException {
        try (PDDocument doc = PDDocument.load(source, memory(destination))) {
            PDPage page = doc.getPage(index);
            PDRectangle box = page.getCropBox();
            try (PDPageContentStream pen = new PDPageContentStream(doc, page,
                    PDPageContentStream.AppendMode.APPEND, true, true)) {
                pen.setStrokingColor(22, 55, 133);
                pen.setLineWidth(Math.min(box.getWidth(), box.getHeight()) * .003f);
                pen.setLineCapStyle(1);
                pen.setLineJoinStyle(1);
                for (List<float[]> stroke : strokes) {
                    boolean first = true;
                    for (float[] point : stroke) {
                        float[] position = pagePoint(box, page.getRotation(), point[0], point[1]);
                        if (first) pen.moveTo(position[0], position[1]);
                        else pen.lineTo(position[0], position[1]);
                        first = false;
                    }
                    if (!first) pen.stroke();
                }
            }
            doc.save(destination);
        }
    }

    private static float[] pagePoint(PDRectangle box, int rotation, float u, float v) {
        float x, y;
        switch (Math.floorMod(rotation, 360)) {
            case 90: x = v; y = u; break;
            case 180: x = 1-u; y = v; break;
            case 270: x = 1-v; y = 1-u; break;
            default: x = u; y = 1-v;
        }
        return new float[] {box.getLowerLeftX() + x * box.getWidth(),
                box.getLowerLeftY() + y * box.getHeight()};
    }

    /**
     * Adiciona a camada de texto pesquisável (OCR) às páginas sem texto
     * embutido. Devolve quantas páginas ficaram SEM camada de texto (1.55,
     * E6): antes, o arquivo era salvo como sucesso mesmo com só parte das
     * páginas com texto — o chamador avisa quantas ficaram de fora. Lança
     * quando NENHUMA página tem texto, como antes.
     */
    static int addSearchableText(Context context, File source, File destination) throws IOException {
        TessBaseAPI[] engine = {null};
        try (InputStream fontData = context.getAssets().open(TEXT_FONT)) {
            // O runner real renderiza a página e lê as linhas com o motor
            // OCR, aberto sob demanda na primeira página sem texto embutido.
            return addSearchableText(fontData, source, destination, pageIndex -> {
                if (engine[0] == null) engine[0] = LocalOcr.open(context);
                Bitmap bitmap = PdfPreview.render(source, pageIndex, 3000).image;
                try {
                    return new OcrPageResult(LocalOcr.lines(engine[0], bitmap),
                            bitmap.getWidth(), bitmap.getHeight());
                } finally { bitmap.recycle(); }
            });
        } finally {
            if (engine[0] != null) engine[0].recycle();
        }
    }

    /** Linhas de OCR de uma página, com o tamanho do render (1.55, E6). */
    interface OcrPageLines {
        OcrPageResult lines(int pageIndex) throws IOException;
    }

    /** Resultado do OCR de uma página: linhas e dimensões do render. */
    static final class OcrPageResult {
        final java.util.List<LocalOcr.Line> lines;
        final int width, height;
        OcrPageResult(java.util.List<LocalOcr.Line> lines, int width, int height) {
            this.lines = lines; this.width = width; this.height = height;
        }
    }

    /**
     * Núcleo de addSearchableText, com o OCR injetável (1.55, E6): o teste
     * passa um runner que devolve linhas vazias sem renderizar (o render e
     * o Tesseract não rodam em JVM). Devolve quantas páginas ficaram SEM
     * camada de texto — página com texto embutido não conta; página sem
     * texto embutido e sem linhas de OCR conta; página cujas linhas não
     * geraram texto também conta. Continua lançando quando NENHUMA página
     * tem texto.
     */
    static int addSearchableText(InputStream fontData, File source, File destination,
                                 OcrPageLines ocr) throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(destination))) {
            if (!document.getCurrentAccessPermission().canExtractContent()) {
                throw new IOException("O PDF restringe a cópia de texto");
            }
            PDFTextStripper extractor = new PDFTextStripper();
            PDType0Font font = null;
            boolean hasText = false;
            int missing = 0;
            for (int i = 0; i < document.getNumberOfPages(); i++) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Operação cancelada");
                extractor.setStartPage(i + 1);
                extractor.setEndPage(i + 1);
                if (!extractor.getText(document).trim().isEmpty()) {
                    hasText = true;
                    continue;
                }
                if (font == null) font = PDType0Font.load(document, fontData);
                OcrPageResult result = ocr.lines(i);
                if (result.lines.isEmpty()) { missing++; continue; }
                PDPage page = document.getPage(i);
                boolean pageHasText = false;
                try (PDPageContentStream content = new PDPageContentStream(document, page,
                        PDPageContentStream.AppendMode.APPEND, true, true)) {
                    for (LocalOcr.Line line : result.lines) {
                        pageHasText |= writeOcrLine(content, font, page, result.width, result.height, line);
                    }
                }
                hasText |= pageHasText;
                if (!pageHasText) missing++;
            }
            if (!hasText) throw new IOException("Nenhum texto foi reconhecido");
            document.save(destination);
            return missing;
        }
    }

    static void writeEditableText(Context context, String text, File target) throws IOException {
        try (PDDocument document = new PDDocument(memory(target));
                InputStream fontData = context.getAssets().open(TEXT_FONT)) {
            PDType0Font font = PDType0Font.load(document, fontData);
            float fontSize = 12, margin = 44, leading = 17;
            PDRectangle paper = PDRectangle.A4;
            float maxWidth = (paper.getWidth() - 2 * margin) * 1000 / fontSize;
            int linesPerPage = (int) ((paper.getHeight() - 2 * margin) / leading);
            java.util.ArrayList<String> lines = new java.util.ArrayList<>();
            for (String paragraph : text.split("\\R", -1)) {
                StringBuilder line = new StringBuilder();
                float width = 0;
                for (String word : supportedText(font, paragraph).trim().split(" +")) {
                    float wordWidth = font.getStringWidth(word);
                    float spacing = line.length() > 0 ? font.getStringWidth(" ") : 0;
                    if (width + spacing + wordWidth > maxWidth && line.length() > 0) {
                        lines.add(line.toString());
                        line.setLength(0);
                        width = 0;
                    }
                    if (line.length() > 0) {
                        line.append(' ');
                        width += spacing;
                    }
                    if (wordWidth <= maxWidth) {
                        line.append(word);
                        width += wordWidth;
                        continue;
                    }
                    for (int position = 0; position < word.length();) {
                        int next = position + Character.charCount(word.codePointAt(position));
                        String character = word.substring(position, next);
                        float letterWidth = font.getStringWidth(character);
                        if (width + letterWidth > maxWidth) {
                            lines.add(line.toString());
                            line.setLength(0);
                            width = 0;
                        }
                        line.append(character);
                        width += letterWidth;
                        position = next;
                    }
                }
                lines.add(line.toString());
            }
            for (int first = 0; first < lines.size(); first += linesPerPage) {
                PDPage page = new PDPage(paper);
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(font, fontSize);
                    content.setLeading(leading);
                    content.newLineAtOffset(margin, paper.getHeight() - margin - fontSize);
                    for (int i = first; i < Math.min(lines.size(), first + linesPerPage); i++) {
                        if (!lines.get(i).isEmpty()) content.showText(lines.get(i));
                        content.newLine();
                    }
                    content.endText();
                }
            }
            document.save(target);
        }
    }

    private static boolean writeOcrLine(PDPageContentStream content, PDType0Font font, PDPage page,
                                        float width, float height, LocalOcr.Line line) throws IOException {
        String text = supportedText(font, line.text);
        if (text.trim().isEmpty()) return false;
        float textWidth = font.getStringWidth(text) / 1000f;
        if (!(textWidth > 0)) return false;
        int[] bounds = line.bounds;
        float left = bounds[0] / width, right = bounds[2] / width, top = bounds[1] / height;
        float baseline = (bounds[3] - .15f * (bounds[3] - bounds[1])) / height;
        PDRectangle box = page.getCropBox();
        int rotation = page.getRotation();
        float[] start = pagePoint(box, rotation, left, baseline);
        float[] end = pagePoint(box, rotation, right, baseline);
        float[] ascender = pagePoint(box, rotation, left, top);
        content.beginText();
        content.setRenderingMode(RenderingMode.NEITHER);
        content.setFont(font, 1);
        content.setTextMatrix(new Matrix((end[0] - start[0]) / textWidth, (end[1] - start[1]) / textWidth,
                (ascender[0] - start[0]) * 1.3f, (ascender[1] - start[1]) * 1.3f, start[0], start[1]));
        content.showText(text);
        content.endText();
        return true;
    }

    private static String supportedText(PDType0Font font, String text) throws IOException {
        StringBuilder result = new StringBuilder();
        for (int offset = 0; offset < text.length();) {
            int code = text.codePointAt(offset);
            offset += Character.charCount(code);
            String character = Character.isWhitespace(code) ? " " : new String(Character.toChars(code));
            try {
                font.encode(character);
                result.append(character);
            } catch (IllegalArgumentException unsupported) {
                result.append('?');
            }
        }
        return result.toString();
    }

    static void compress(File source, File destination, int maxSide, float quality) throws IOException {
        try (PDDocument doc = PDDocument.load(source, memory(destination))) {
            java.util.Set<COSDictionary> visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (PDPage page : doc.getPages()) compressImages(doc, page.getResources(), visited, maxSide, quality);
            doc.save(destination);
        }
        if (destination.length() >= source.length()) {
            java.nio.file.Files.copy(source.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void compressImages(PDDocument doc, PDResources resources, java.util.Set<COSDictionary> visited,
                                       int maxSide, float quality) throws IOException {
        if (resources == null || !visited.add(resources.getCOSObject())) return;
        for (COSName name : resources.getXObjectNames()) {
            PDXObject object = resources.getXObject(name);
            if (object instanceof PDFormXObject) {
                compressImages(doc, ((PDFormXObject) object).getResources(), visited, maxSide, quality);
            } else if (object instanceof PDImageXObject) {
                PDImageXObject image = (PDImageXObject) object;
                if (image.getBitsPerComponent() != 8 || image.isStencil() || image.getCOSObject().getLength() < 16384
                        || image.getCOSObject().containsKey(COSName.SMASK) || image.getCOSObject().containsKey(COSName.MASK)
                        || image.getCOSObject().containsKey(COSName.OC) || image.getCOSObject().containsKey(COSName.STRUCT_PARENT)
                        || (long)image.getWidth() * image.getHeight() > 12000000) continue;
                int sample = Math.max(1, (int) Math.ceil(Math.max(image.getWidth(), image.getHeight()) / (double)maxSide));
                PDImageXObject replacement;
                try {
                    android.graphics.Bitmap bitmap = image.getImage(null, sample);
                    if (bitmap == null) continue;
                    // PDFBox may cache the bitmap for other references to this image.
                    java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
                    if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, Math.round(100 * quality), jpeg)) continue;
                    replacement = JPEGFactory.createFromByteArray(doc, jpeg.toByteArray());
                } catch (IOException | UnsupportedOperationException unsupportedImage) {
                    continue;
                }
                if (replacement.getCOSObject().getLength() < image.getCOSObject().getLength()) {
                    replacement.setInterpolate(image.getInterpolate());
                    resources.put(name, replacement);
                }
            }
        }
    }

    static String readText(File source, int page) throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(source))) {
            PDFTextStripper extractor = new PDFTextStripper();
            extractor.setStartPage(page);
            extractor.setEndPage(page);
            return extractor.getText(document);
        }
    }

    static void protect(File source, String password, File destination) throws IOException {
        try (PDDocument document = PDDocument.load(source, memory(destination))) {
            StandardProtectionPolicy policy = new StandardProtectionPolicy(
                    UUID.randomUUID().toString(), password, new AccessPermission());
            policy.setEncryptionKeyLength(256);
            document.protect(policy);
            document.save(destination);
        }
    }
}
