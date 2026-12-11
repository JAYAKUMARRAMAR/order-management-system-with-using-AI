package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class TextChunkerTest {

    @Test
    void splitsTextIntoConfiguredChunkSizes() {
        TextChunker chunker = new TextChunker(4, 0);

        assertEquals(
                List.of("abcd", "efgh", "ij"),
                chunker.chunk("abcdefghij"));
    }

    @Test
    void includesConfiguredOverlapBetweenChunks() {
        TextChunker chunker = new TextChunker(4, 2);

        assertEquals(
                List.of("abcd", "cdef", "efgh", "ghij"),
                chunker.chunk("abcdefghij"));
    }

    @Test
    void returnsEmptyListForNullOrBlankInput() {
        TextChunker chunker = new TextChunker(4, 1);

        assertEquals(List.of(), chunker.chunk(null));
        assertEquals(List.of(), chunker.chunk(""));
        assertEquals(List.of(), chunker.chunk(" \r\n\t"));
    }

    @Test
    void rejectsInvalidChunkSizeAndOverlap() {
        assertThrows(IllegalArgumentException.class, () -> new TextChunker(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new TextChunker(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> new TextChunker(4, -1));
        assertThrows(IllegalArgumentException.class, () -> new TextChunker(4, 4));
    }

    @Test
    void keepsShortDocumentsAsOneUnmodifiedChunk() {
        TextChunker chunker = new TextChunker(10, 3);
        String text = "  short\n";

        assertEquals(List.of(text), chunker.chunk(text));
    }

    @Test
    void preservesUnicodeCharactersAcrossOverlappingChunks() {
        TextChunker chunker = new TextChunker(2, 1);
        String text = "A😀BC";

        assertEquals(List.of("A😀", "😀B", "BC"), chunker.chunk(text));
    }
}
