package com.project.knowledgegraph.common;

import org.springframework.http.HttpStatus;

/** Something this request depends on is unavailable, too slow, or answered with something unusable (HTTP 502-504). */
public class DependencyException extends RuntimeException {

    private final HttpStatus status;

    public DependencyException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
