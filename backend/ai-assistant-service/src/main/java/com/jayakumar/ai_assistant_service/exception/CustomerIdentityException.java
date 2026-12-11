package com.jayakumar.ai_assistant_service.exception;

public class CustomerIdentityException extends IllegalArgumentException {

    public CustomerIdentityException(String message) {
        super(message);
    }

    public CustomerIdentityException(String message, Throwable cause) {
        super(message, cause);
    }
}
