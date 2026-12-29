package com.project.knowledgegraph.common;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Decides which concept domains a requested topic covers: case-insensitive, on whole words. "OS" covers "OS" and
 * "CS3401 OS Lab" but not "Philosophy"; "C" covers neither "C++" nor "C#".
 */
public final class DomainMatcher {

    private static final String WORD_CHAR = "[\\p{L}\\p{N}+#]";

    private DomainMatcher() {}

    /**
     * Regular expression for Cypher's {@code =~}, which takes Java regex syntax and matches the whole string.
     * Empty when the topic is blank or "ALL", meaning no restriction.
     */
    public static String pattern(String topic) {
        if (topic == null || topic.isBlank() || "ALL".equalsIgnoreCase(topic.trim())) return "";
        String words = Arrays.stream(topic.trim().split("[\\s_-]+"))
                .filter(w -> !w.isEmpty())
                .map(Pattern::quote)
                .collect(Collectors.joining("[\\s_-]+"));
        if (words.isEmpty()) words = Pattern.quote(topic.trim());
        return "(?ius).*(?<!" + WORD_CHAR + ")" + words + "(?!" + WORD_CHAR + ").*";
    }
}
