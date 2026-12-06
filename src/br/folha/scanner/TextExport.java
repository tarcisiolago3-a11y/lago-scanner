package br.folha.scanner;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class TextExport {
    enum Format {
        WORD("Word · texto editável", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        PDF("PDF · texto editável", "pdf", "application/pdf"),
        TEXT("Texto simples", "txt", "text/plain"),
        HTML("Página HTML", "html", "text/html"),
        MARKDOWN("Markdown", "md", "text/markdown");

        final String title, extension, mime;
        Format(String title, String extension, String mime) {
            this.title = title;
            this.extension = extension;
            this.mime = mime;
        }
    }

    static void write(android.content.Context context, File destination, String text, Format format) throws IOException {
        if (format == Format.PDF) {
            PdfTools.writeEditableText(context, text, destination);
        } else if (format == Format.WORD) {
            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(destination))) {
                entry(zip, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
                entry(zip, "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
                StringBuilder xml = new StringBuilder("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
                for (String line : text.split("\\r\\n|[\\r\\n]", -1)) {
                    xml.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(escape(line)).append("</w:t></w:r></w:p>");
                }
                entry(zip, "word/document.xml", xml.append("<w:sectPr/></w:body></w:document>").toString());
            }
        } else {
            String result = format == Format.HTML ? "<!doctype html><meta charset=\"utf-8\"><title>Lago Scanner</title><pre style=\"white-space:pre-wrap\">" + escape(text) + "</pre>" : text;
            Files.write(destination.toPath(), result.getBytes(StandardCharsets.UTF_8));
        }
    }

    static String escape(String text) {
        StringBuilder result = new StringBuilder();
        text.codePoints().filter(cp -> cp == 9 || cp == 10 || cp == 13 || cp >= 32 && cp <= 0xd7ff
                || cp >= 0xe000 && cp <= 0xfffd || cp >= 0x10000).forEach(result::appendCodePoint);
        return result.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static void entry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
