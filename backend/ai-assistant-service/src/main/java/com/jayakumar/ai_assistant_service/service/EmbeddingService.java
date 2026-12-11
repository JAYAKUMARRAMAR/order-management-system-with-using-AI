package com.jayakumar.ai_assistant_service.service;

import java.util.List;

public interface EmbeddingService {

    List<List<Double>> embed(List<String> inputs);
}
