package com.jayakumar.ai_assistant_service.service;

import java.util.List;
import java.util.regex.Pattern;

import com.jayakumar.ai_assistant_service.client.OllamaClient;
import com.jayakumar.ai_assistant_service.dto.AiTaskRequest;
import com.jayakumar.ai_assistant_service.dto.OllamaChatResponse;
import com.jayakumar.ai_assistant_service.dto.RetrievedChunk;
import org.springframework.util.StringUtils;

final class RagLiveDiagnosticGenerationSupport {

    private static final Pattern UNSAFE_FILENAME_CHARACTERS =
            Pattern.compile("[\\p{Cntrl}\\[\\]]");

    private RagLiveDiagnosticGenerationSupport() {
    }

    static GeneratedAnswer generate(
            AiTaskRequest request,
            List<RetrievedChunk> retrievedChunks,
            PromptBuilder promptBuilder,
            OllamaClient ollamaClient) {
        BuiltAiPrompt prompt = promptBuilder.buildPrompt(request, retrievedChunks);
        OllamaChatResponse response = ollamaClient.chat(prompt.messages());
        if (response == null
                || response.message() == null
                || !StringUtils.hasText(response.message().content())) {
            throw new IllegalStateException("Ollama returned an empty response");
        }
        return new GeneratedAnswer(
                appendSources(response.message().content(), prompt.sources()),
                prompt.sources());
    }

    private static String appendSources(
            String answer,
            List<RetrievedChunk> sources) {
        StringBuilder result = new StringBuilder(answer.stripTrailing())
                .append("\n\nSources:\n");
        for (RetrievedChunk source : sources) {
            result.append("- ")
                    .append(source.citationId())
                    .append(' ')
                    .append(safeFileName(source.fileName()))
                    .append(" (chunk ")
                    .append(source.chunkIndex() + 1)
                    .append(")\n");
        }
        return result.toString().stripTrailing();
    }

    private static String safeFileName(String fileName) {
        String safeName = UNSAFE_FILENAME_CHARACTERS.matcher(fileName).replaceAll("_");
        int codePointCount = safeName.codePointCount(0, safeName.length());
        if (codePointCount > 160) {
            safeName = safeName.substring(0, safeName.offsetByCodePoints(0, 160));
        }
        return safeName;
    }

    record GeneratedAnswer(
            String answer,
            List<RetrievedChunk> sources) {
    }
}
