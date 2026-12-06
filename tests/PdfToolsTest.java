package br.folha.scanner;

import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/**
 * Testa merge, extract, rotate, protect e pageCount com PDFs pequenos gerados no próprio
 * teste. Precisa do stub de android.util.Log gerado pelo run.sh: o PDFBox-Android chama
 * Log.d durante o merge e o Log do android.jar é um stub que lança "Stub!".
 * O que NÃO é testável em JVM está no TESTES-RESOLUCAO.md.
 */
public final class PdfToolsTest {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("pdftools-test").toFile();
        try {
            File first = pdf(dir, "a.pdf", 2);
            File second = pdf(dir, "b.pdf", 1);

            // merge() junta as páginas na ordem.
            File merged = new File(dir, "merged.pdf");
            PdfTools.merge(Arrays.asList(first, second), merged);
            check(PdfTools.pageCount(merged) == 3, "merge() de 2 + 1 páginas dá 3 páginas.");
            File single = new File(dir, "single.pdf");
            PdfTools.merge(Collections.singletonList(first), single);
            check(PdfTools.pageCount(single) == 2, "merge() de um único PDF mantém as páginas.");

            // extract() com intervalo 1-based e extractSelected() com índices 0-based.
            File extracted = new File(dir, "extracted.pdf");
            PdfTools.extract(merged, 2, 3, extracted);
            check(PdfTools.pageCount(extracted) == 2, "extract(2, 3) devolve as páginas 2 e 3.");
            File selected = new File(dir, "selected.pdf");
            PdfTools.extractSelected(merged, new int[]{0, 2}, selected);
            check(PdfTools.pageCount(selected) == 2, "extractSelected({0, 2}) devolve 2 páginas.");
            File one = new File(dir, "one.pdf");
            PdfTools.extract(merged, 1, 1, one);
            check(PdfTools.pageCount(one) == 1, "extract(1, 1) devolve só a primeira página.");

            // Validação de intervalo: não precisa de PDF e falha antes de abrir o arquivo.
            expectIo(() -> PdfTools.extract(merged, 0, 1, new File(dir, "x.pdf")), "extract com first 0");
            expectIo(() -> PdfTools.extract(merged, 3, 2, new File(dir, "x.pdf")), "extract com last < first");
            expectIo(() -> PdfTools.extract(merged, -1, 2, new File(dir, "x.pdf")), "extract com first negativo");
            expectIo(() -> PdfTools.extractSelected(merged, new int[]{3}, new File(dir, "x.pdf")),
                    "extractSelected com índice além do fim");
            expectIo(() -> PdfTools.extractSelected(merged, new int[]{-1}, new File(dir, "x.pdf")),
                    "extractSelected com índice negativo");
            expectIo(() -> PdfTools.extract(new File(dir, "inexistente.pdf"), 1, 1, new File(dir, "x.pdf")),
                    "extract de arquivo inexistente");

            // rotatePage() gira 90 graus a cada chamada.
            File rotated = new File(dir, "rotated.pdf");
            PdfTools.rotatePage(merged, 0, rotated);
            try (PDDocument document = PDDocument.load(rotated)) {
                check(document.getPage(0).getRotation() == 90, "rotatePage() gira a página para 90 graus.");
                check(document.getPage(1).getRotation() == 0, "rotatePage() não mexe nas outras páginas.");
            }
            File rotatedTwice = new File(dir, "rotated2.pdf");
            PdfTools.rotatePage(rotated, 0, rotatedTwice);
            try (PDDocument document = PDDocument.load(rotatedTwice)) {
                check(document.getPage(0).getRotation() == 180, "Segundo rotatePage() chega a 180 graus.");
            }

            // protect() cifra o PDF: sem senha não abre; com a senha, abre com as 3 páginas.
            File protectedFile = new File(dir, "protected.pdf");
            PdfTools.protect(merged, "segredo", protectedFile);
            check(protectedFile.length() > 0, "protect() gera um arquivo não vazio.");
            try {
                PDDocument.load(protectedFile);
                throw new AssertionError("PDF protegido deveria exigir senha.");
            } catch (IOException expected) {
                check(expected.getClass().getSimpleName().contains("InvalidPassword"),
                        "Abrir PDF protegido sem senha falha com InvalidPasswordException.");
            }
            try (PDDocument document = PDDocument.load(protectedFile, "segredo")) {
                check(document.getNumberOfPages() == 3, "PDF protegido abre com a senha e mantém 3 páginas.");
            }

            // readText() de página em branco devolve texto vazio.
            check(PdfTools.readText(merged, 1).trim().isEmpty(), "readText() de página em branco é vazio.");

            // E6 (1.55): addSearchableText devolve quantas páginas ficaram
            // SEM camada de texto. O runner de OCR do teste devolve linhas
            // vazias sem renderizar (render e Tesseract não rodam em JVM);
            // a página com texto embutido não conta, a em branco conta.
            File mixed = textPdf(dir, "mixed.pdf", new String[]{"Olá mundo", null});
            File searchable = new File(dir, "searchable.pdf");
            int missing = PdfTools.addSearchableText(fontStream(), mixed, searchable,
                    page -> new PdfTools.OcrPageResult(Collections.emptyList(), 1000, 1000));
            check(missing == 1, "PDF com 1 página em branco e OCR vazio devia ter 1 sem texto, saiu " + missing);
            check(searchable.length() > 0, "addSearchableText() gera o PDF de saída.");
            File allText = textPdf(dir, "alltext.pdf", new String[]{"Um", "Dois"});
            File searchableAll = new File(dir, "searchable-all.pdf");
            check(PdfTools.addSearchableText(fontStream(), allText, searchableAll,
                    page -> new PdfTools.OcrPageResult(Collections.emptyList(), 1000, 1000)) == 0,
                    "PDF com texto embutido em todas as páginas devia ter 0 sem texto.");
            File allBlank = pdf(dir, "blank.pdf", 2);
            expectIo(() -> PdfTools.addSearchableText(fontStream(), allBlank, new File(dir, "x.pdf"),
                    page -> new PdfTools.OcrPageResult(Collections.emptyList(), 1000, 1000)),
                    "PDF sem nenhum texto continua lançando.");

            // E11 (1.55): marca d'água com caractere não suportado — devolve
            // o caractere; só texto latino devolve null.
            check(PdfTools.firstUnsupportedWatermarkChar("Lago Scanner 2026", fontStream()) == null,
                    "Marca d'água só com texto latino não tem caractere não suportado.");
            check("😀".equals(PdfTools.firstUnsupportedWatermarkChar("Lago 😀", fontStream())),
                    "Marca d'água com emoji devia devolver o emoji.");
            check("漢".equals(PdfTools.firstUnsupportedWatermarkChar("Lago 漢字", fontStream())),
                    "Marca d'água com CJK devia devolver o primeiro caractere CJK.");

            System.out.println("Todos os testes do PdfTools passaram.");
        } finally {
            deleteTree(dir);
        }
    }

    private static File pdf(File dir, String name, int pages) throws IOException {
        File file = new File(dir, name);
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < pages; i++) document.addPage(new PDPage());
            document.save(file);
        }
        return file;
    }

    /** PDF com texto embutido nas páginas com texto não nulo (null = em branco). */
    private static File textPdf(File dir, String name, String[] texts) throws IOException {
        File file = new File(dir, name);
        try (PDDocument document = new PDDocument();
                java.io.InputStream fontData = fontStream()) {
            com.tom_roush.pdfbox.pdmodel.font.PDType0Font font =
                    com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(document, fontData);
            for (String text : texts) {
                PDPage page = new PDPage();
                document.addPage(page);
                if (text == null) continue;
                try (com.tom_roush.pdfbox.pdmodel.PDPageContentStream content =
                        new com.tom_roush.pdfbox.pdmodel.PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(font, 12);
                    content.newLineAtOffset(50, 700);
                    content.showText(text);
                    content.endText();
                }
            }
            document.save(file);
        }
        return file;
    }

    /** A fonte LiberationSans do AAR do PDFBox, descompactada no classpath pelo run.sh. */
    private static java.io.InputStream fontStream() {
        java.io.InputStream stream = PdfToolsTest.class.getResourceAsStream(
                "/com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf");
        if (stream == null) throw new AssertionError("Fonte LiberationSans não encontrada no classpath.");
        return stream;
    }

    private interface IoAction { void run() throws IOException; }

    private static void expectIo(IoAction action, String description) {
        try {
            action.run();
            throw new AssertionError("A operação deveria falhar: " + description + ".");
        } catch (IOException expected) {
            // Comportamento esperado.
        }
    }

    private static void deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
