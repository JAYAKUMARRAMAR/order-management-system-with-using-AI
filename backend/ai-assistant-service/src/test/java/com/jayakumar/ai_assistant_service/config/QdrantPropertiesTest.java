package com.jayakumar.ai_assistant_service.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class QdrantPropertiesTest {

    @Test
    void preservesProductionReadTimeoutDefault() {
        assertEquals(10000, new QdrantProperties().getReadTimeout());
    }

    @Test
    void bindsEvaluationReadTimeoutOverrideInTestSource() {
        SystemEnvironmentPropertySource source =
                new SystemEnvironmentPropertySource(
                        "testEnvironment",
                        Map.of(
                                "RAG_LIVE_EVALUATION_QDRANT_READ_TIMEOUT_MS",
                                "60000"));

        String override = source.getProperty(
                "RAG_LIVE_EVALUATION_QDRANT_READ_TIMEOUT_MS").toString();
        assertEquals("60000", override);
    }

    @Test
    void bindsExplicitQdrantReadTimeout() {
        MapConfigurationPropertySource source =
                new MapConfigurationPropertySource();
        source.put("qdrant.read-timeout", "60000");

        QdrantProperties properties = new Binder(source)
                .bind("qdrant", Bindable.of(QdrantProperties.class))
                .orElseThrow(IllegalStateException::new);
        assertEquals(60000, properties.getReadTimeout());
    }
}
