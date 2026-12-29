package com.project.knowledgegraph.common;

/** The request is valid, but not in the current state of the entity (HTTP 409). */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
