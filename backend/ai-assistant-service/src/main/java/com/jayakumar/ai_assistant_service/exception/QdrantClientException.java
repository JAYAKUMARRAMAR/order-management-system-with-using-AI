package com.jayakumar.ai_assistant_service.exception;

public class QdrantClientException extends RuntimeException {
    private final Integer httpStatus;
    private final String responseDetails;
    private final boolean timeout;

    public QdrantClientException(String message) {
        this(message, null, null, false);
    }

    public QdrantClientException(String message, Throwable cause) {
        this(message, cause, null, cause != null
                && (containsCause(cause, java.net.http.HttpTimeoutException.class)
                        || containsCause(cause, java.net.SocketTimeoutException.class)
                        || cause.getMessage() != null
                        && cause.getMessage().toLowerCase(java.util.Locale.ROOT).contains("timed out")));
    }

    public QdrantClientException(
            String message,
            Throwable cause,
            Integer httpStatus,
            String responseDetails,
            boolean timeout) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.responseDetails = responseDetails;
        this.timeout = timeout;
    }

    private QdrantClientException(
            String message,
            Integer httpStatus,
            String responseDetails,
            boolean timeout) {
        super(message);
        this.httpStatus = httpStatus;
        this.responseDetails = responseDetails;
        this.timeout = timeout;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public String getResponseDetails() {
        return responseDetails;
    }

    public boolean isTimeout() {
        return timeout;
    }

    private static boolean containsCause(Throwable failure, Class<?> causeType) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (causeType.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
