package com.project.knowledgegraph.auth;

import org.springframework.http.HttpStatus;

/** The caller is not authenticated, not allowed, or identified itself in an invalid way. */
public class AuthException extends RuntimeException {
    private final HttpStatus status;

    AuthException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
