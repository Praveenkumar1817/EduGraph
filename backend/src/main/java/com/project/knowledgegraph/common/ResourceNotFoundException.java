package com.project.knowledgegraph.common;

/** The requested entity does not exist, or is not visible to the calling user. */
public class ResourceNotFoundException extends IllegalArgumentException {
    public ResourceNotFoundException(String message) {
        super(message);
    }
}
