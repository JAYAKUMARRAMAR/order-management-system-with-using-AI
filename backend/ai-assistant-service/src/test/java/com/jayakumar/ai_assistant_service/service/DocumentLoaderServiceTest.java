package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.jayakumar.ai_assistant_service.dto.LoadedDocument;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class DocumentLoaderServiceTest {

    private static final long MAX_DOCUMENT_SIZE_BYTES = 1024L * 1024;

    private final DocumentLoaderService documentLoaderService = new DocumentLoaderService();

    @Test
    void loadsPdfText() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "notes.pdf",
                "application/pdf",
                createPdf("PDF extracted text"));

        LoadedDocument document = documentLoaderService.loadDocument(file);

        assertEquals("notes.pdf", document.fileName());
        assertEquals("PDF extracted text", document.content().trim());
        assertEquals("application/pdf", document.contentType());
    }

    @Test
    void loadsUtf8TextFile() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "notes.TXT",
                "text/plain",
                "Résumé text".getBytes(StandardCharsets.UTF_8));

        LoadedDocument document = documentLoaderService.loadDocument(file);

        assertEquals("notes.TXT", document.fileName());
        assertEquals("Résumé text", document.content());
        assertEquals("text/plain", document.contentType());
    }

    @Test
    void loadsMarkdownFile() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "notes.markdown",
                "text/markdown",
                "# Notes".getBytes(StandardCharsets.UTF_8));

        LoadedDocument document = documentLoaderService.loadDocument(file);

        assertEquals("# Notes", document.content());
        assertEquals("text/markdown", document.contentType());
    }

    @Test
    void rejectsNullAndEmptyFiles() {
        assertThrows(
                IllegalArgumentException.class,
                () -> documentLoaderService.loadDocument(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> documentLoaderService.loadDocument(
                        new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0])));
    }

    @Test
    void rejectsUnsupportedExtensions() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "notes.docx",
                "application/octet-stream",
                "Not supported".getBytes(StandardCharsets.UTF_8));

        assertThrows(
                IllegalArgumentException.class,
                () -> documentLoaderService.loadDocument(file));
    }

    @Test
    void rejectsFilesAboveOneMebibyte() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "large.txt",
                "text/plain",
                new byte[(int) MAX_DOCUMENT_SIZE_BYTES + 1]);

        assertThrows(
                IllegalArgumentException.class,
                () -> documentLoaderService.loadDocument(file));
    }

    @Test
    void rejectsDocumentsWithoutExtractableText() throws IOException {
        MockMultipartFile textFile = new MockMultipartFile(
                "file",
                "blank.txt",
                "text/plain",
                " \r\n\t".getBytes(StandardCharsets.UTF_8));
        MockMultipartFile pdfFile = new MockMultipartFile(
                "file",
                "blank.pdf",
                "application/pdf",
                createPdf(null));

        assertThrows(
                IllegalArgumentException.class,
                () -> documentLoaderService.loadDocument(textFile));
        assertThrows(
                IllegalArgumentException.class,
                () -> documentLoaderService.loadDocument(pdfFile));
    }

    private static byte[] createPdf(String text) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            if (text != null) {
                try (PDPageContentStream contentStream =
                        new PDPageContentStream(document, page)) {
                    contentStream.beginText();
                    contentStream.setFont(
                            new PDType1Font(Standard14Fonts.FontName.HELVETICA),
                            12);
                    contentStream.newLineAtOffset(25, 700);
                    contentStream.showText(text);
                    contentStream.endText();
                }
            }

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        }
    }
}
