package com.jayakumar.ai_assistant_service.service;

import java.io.IOException;
import java.util.Locale;

import com.jayakumar.ai_assistant_service.dto.LoadedDocument;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentLoaderService {

    private static final long MAX_DOCUMENT_SIZE_BYTES = 1024L * 1024;
    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final String TEXT_CONTENT_TYPE = "text/plain";
    private static final String MARKDOWN_CONTENT_TYPE = "text/markdown";

    public LoadedDocument loadDocument(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Document file must not be empty");
        }
        if (file.getSize() > MAX_DOCUMENT_SIZE_BYTES) {
            throw new IllegalArgumentException("Document exceeds the 1 MiB size limit");
        }

        String fileName = getFileName(file.getOriginalFilename());
        String extension = getExtension(fileName);
        byte[] bytes = file.getBytes();
        String content;
        String contentType;

        switch (extension) {
            case "pdf" -> {
                content = extractPdfText(bytes);
                contentType = PDF_CONTENT_TYPE;
            }
            case "txt" -> {
                content = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                contentType = TEXT_CONTENT_TYPE;
            }
            case "md", "markdown" -> {
                content = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                contentType = MARKDOWN_CONTENT_TYPE;
            }
            default -> throw new IllegalArgumentException("Unsupported document file type");
        }

        if (!StringUtils.hasText(content)) {
            throw new IllegalArgumentException("Document contains no extractable text");
        }

        return new LoadedDocument(fileName, content, contentType);
    }

    private static String extractPdfText(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static String getFileName(String originalFilename) {
        if (!StringUtils.hasText(originalFilename)) {
            throw new IllegalArgumentException("Document filename is required");
        }

        String normalizedFilename = originalFilename.replace('\\', '/');
        int separatorIndex = normalizedFilename.lastIndexOf('/');
        String fileName = normalizedFilename.substring(separatorIndex + 1);
        if (!StringUtils.hasText(fileName)) {
            throw new IllegalArgumentException("Document filename is required");
        }
        return fileName;
    }

    private static String getExtension(String fileName) {
        int extensionIndex = fileName.lastIndexOf('.');
        if (extensionIndex < 0 || extensionIndex == fileName.length() - 1) {
            throw new IllegalArgumentException("Unsupported document file type");
        }
        return fileName.substring(extensionIndex + 1).toLowerCase(Locale.ROOT);
    }
}
