package com.jayakumar.ai_assistant_service.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class OllamaPropertiesTest {

    @Test
    void usesProductionGenerationDefaults() {
        OllamaProperties properties = new OllamaProperties();

        assertEquals("nomic-embed-text", properties.getEmbeddingModel());
        assertFalse(properties.isThink());
        assertEquals(256, properties.getNumPredict());
        assertEquals(5000, properties.getConnectTimeout());
        assertEquals(240000, properties.getReadTimeout());
    }

    @Test
    void bindsApplicationPropertyOverrides() {
        MapConfigurationPropertySource source = new MapConfigurationPropertySource();
        source.put("ollama.embedding-model", "custom-embedding-model");
        source.put("ollama.think", "true");
        source.put("ollama.num-predict", "128");

        OllamaProperties properties = new Binder(source)
                .bind("ollama", Bindable.of(OllamaProperties.class))
                .orElseThrow(IllegalStateException::new);

        assertEquals("custom-embedding-model", properties.getEmbeddingModel());
        assertTrue(properties.isThink());
        assertEquals(128, properties.getNumPredict());
    }

    @Test
    void bindsEnvironmentVariableOverrides() {
        SystemEnvironmentPropertySource source = new SystemEnvironmentPropertySource(
                "testEnvironment",
                Map.of(
                        "OLLAMA_EMBEDDING_MODEL", "environment-embedding-model",
                        "OLLAMA_THINK", "true",
                        "OLLAMA_NUM_PREDICT", "64"));

        OllamaProperties properties = new Binder(ConfigurationPropertySources.from(source))
                .bind("ollama", Bindable.of(OllamaProperties.class))
                .orElseThrow(IllegalStateException::new);

        assertEquals("environment-embedding-model", properties.getEmbeddingModel());
        assertTrue(properties.isThink());
        assertEquals(64, properties.getNumPredict());
    }
}
