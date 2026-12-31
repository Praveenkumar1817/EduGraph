package com.project.knowledgegraph.chunk.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Decides which concepts a passage is about. The closest embedding alone does not tell: some concept is always the
 * closest, also for a passage about something else. So a concept has to be named in the passage and be close to it, or,
 * when the passage uses other words ("inherits" for Inheritance), be the closest of all and very close.
 * The limits are cosines of bge-small-en-v1.5, measured on labelled passages of all domains.
 */
public final class ConceptMatcher {

    /** @param cosine similarity of concept and passage, from -1 to 1 */
    public record Candidate(String id, String name, String domain, double cosine) {}

    static final int MAX_CONCEPTS = 3;
    static final double NAMED = 0.55;
    /** For names that mean something else in another subject: a "user interface" in OS notes is no OOP Interface. */
    static final double NAMED_IN_OTHER_DOMAIN = 0.65;
    static final double NOT_NAMED = 0.70;
    /** By how much a concept that is not named has to be closer than those that are. */
    static final double CLEARLY_CLOSER = 0.04;
    private static final int DOMAIN_VOTERS = 5;

    private ConceptMatcher() {}

    /** The concepts of the passage, the closest first. Empty when it is about none of them. */
    public static List<Candidate> match(String text, List<Candidate> candidates) {
        if (text == null || candidates.isEmpty()) return List.of();
        List<Candidate> ranked = candidates.stream().sorted(Comparator.comparingDouble(Candidate::cosine).reversed()).toList();
        String domain = dominantDomain(ranked);

        List<Candidate> matches = new ArrayList<>();
        for (Candidate c : ranked) {
            double limit = domain.equals(domainOf(c)) ? NAMED : NAMED_IN_OTHER_DOMAIN;
            if (c.cosine() >= limit && isNamed(c.name(), text)) matches.add(c);
        }
        Candidate closest = ranked.get(0);
        // A passage that names Deadlock but not Deadlock Prevention is about the former
        boolean variantOfMatch = matches.stream().anyMatch(m -> lower(closest.name()).contains(lower(m.name())));
        boolean clearlyCloser = matches.stream().allMatch(m -> closest.cosine() - m.cosine() >= CLEARLY_CLOSER);
        if (closest.cosine() >= NOT_NAMED && !variantOfMatch && clearlyCloser) matches.add(0, closest);
        // A passage about Deadlock Prevention, Avoidance and Detection is about Deadlock first of all
        List<Candidate> general = matches.stream()
                .filter(m -> matches.stream().filter(o -> lower(o.name()).startsWith(lower(m.name()) + " ")).count() >= 2).toList();
        matches.removeAll(general);
        matches.addAll(0, general);
        return List.copyOf(matches.subList(0, Math.min(MAX_CONCEPTS, matches.size())));
    }

    static boolean isNamed(String name, String text) {
        return name != null && !name.isBlank() && namePattern(name).matcher(text).find();
    }

    /** Finds a name as whole words, singular or plural, with spaces or hyphens between them. */
    public static Pattern namePattern(String name) {
        String[] words = name.trim().split("[\\s_/-]+");
        String last = words[words.length - 1];
        String start = Arrays.stream(words, 0, words.length - 1).map(w -> Pattern.quote(w) + "[\\s_/-]+").collect(Collectors.joining());
        String regex = "(?<![\\p{L}\\p{N}])" + start + singularOrPlural(last) + "(?![\\p{L}\\p{N}])";
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static String singularOrPlural(String word) {
        String w = lower(word);
        String stem = Pattern.quote(word.substring(0, word.length() - 1));
        if (w.length() > 2 && w.endsWith("y")) return stem + "(?:y|ies)";
        if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss")) return stem + "s?";
        return Pattern.quote(word) + "(?:s|es)?";
    }

    private static String dominantDomain(List<Candidate> ranked) {
        Map<String, Double> votes = new HashMap<>();
        ranked.stream().limit(DOMAIN_VOTERS).forEach(c -> votes.merge(domainOf(c), c.cosine(), Double::sum));
        return votes.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
    }

    private static String domainOf(Candidate c) {
        return c.domain() == null ? "" : c.domain();
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
