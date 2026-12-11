package com.jayakumar.ai_assistant_service.exception;

public class DocumentIngestionException extends RuntimeException {

    public DocumentIngestionException(String message) {
        super(message);
    }

    public DocumentIngestionException(String message, Throwable cause) {
        super(message, cause);
    }
}
