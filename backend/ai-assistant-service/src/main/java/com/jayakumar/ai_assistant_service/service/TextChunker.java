package com.jayakumar.ai_assistant_service.service;

import java.util.ArrayList;
import java.util.List;

public class TextChunker {

    private final int chunkSize;
    private final int overlap;

    public TextChunker(int chunkSize, int overlap) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("Chunk size must be greater than zero");
        }
        if (overlap < 0 || overlap >= chunkSize) {
            throw new IllegalArgumentException(
                    "Overlap must be non-negative and smaller than chunk size");
        }
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    public List<String> chunk(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }

        int totalCodePoints = text.codePointCount(0, text.length());
        List<String> chunks = new ArrayList<>();
        int startCodePoint = 0;
        int startIndex = 0;

        while (startCodePoint < totalCodePoints) {
            int endCodePoint = (int) Math.min(
                    (long) startCodePoint + chunkSize,
                    totalCodePoints);
            int endIndex = text.offsetByCodePoints(
                    startIndex,
                    endCodePoint - startCodePoint);
            chunks.add(text.substring(startIndex, endIndex));

            if (endCodePoint == totalCodePoints) {
                break;
            }

            startCodePoint = endCodePoint - overlap;
            startIndex = text.offsetByCodePoints(endIndex, -overlap);
        }

        return chunks;
    }
}
