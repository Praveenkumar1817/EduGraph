package com.project.knowledgegraph.concept.service;

import com.project.knowledgegraph.chunk.service.ConceptMatcher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads from the sentences of a document which concept has to be known before which. Two kinds of sentences tell:
 * those that say so ("Before learning X, know Y", "X is based on Y"), and definitions, since a concept that is defined
 * by another one cannot be understood without it ("NoSQL is a database that ..."). That one concept comes before
 * another in the text does not tell, so it is not used.
 */
public final class PrerequisiteFinder {

    public record Concept(String id, String name, String domain) {}

    public record Passage(String id, String text) {}

    /** @param stated whether the text says it in so many words, rather than by a definition */
    public record Link(String prerequisiteId, String dependentId, boolean stated, String evidence, String chunkId) {}

    private record Mention(Concept concept, int start, int end) {}

    private static final int MAX_EVIDENCE = 300;
    private static final int MAX_DEFINITION_WORDS = 30;

    private static final Pattern SENTENCES = Pattern.compile("(?<=[.!?])\\s+(?=[\"'(]?\\p{Lu})|\\n+");
    private static final Pattern SUBJECT_LEAD = Pattern.compile("(?i)\\s*(?:[•*-]\\s*)?(?:in [^,.]{3,60},\\s*)?(?:an? |the )?");
    private static final Pattern AFTER_SUBJECT = Pattern.compile("(?i)\\s*(?:\\([^)]{1,60}\\)\\s*)?");
    private static final Pattern DEFINES = Pattern.compile("(?i)(?:is (?:an?|the)|are(?! \\w+(?:ed|en|ing|ly)\\b)(?! (?:not|also|used|often|one)\\b)|refers? to|means"
            + "|(?:is|are|can be) defined as)\\s+");
    private static final Pattern VERB = Pattern.compile("(?i)\\s(?=(?:is|are|refers?|means|can)\\s)");
    private static final Pattern SUBJECT_TAIL = Pattern.compile("(?i)\\s+(?:in|for|of)\\s.*");
    /** What follows is part of the concept, an example or a contrast, and no condition to understand it */
    private static final Pattern NO_CONDITION = Pattern.compile("(?i)\\b(?:manag|provid|control|includ|consist|contain|support|compris|offer|creat|schedul|handl|coordinat|combin)\\w*"
            + "|\\b(?:such as|for example|e\\.g|like|unlike|whereas|while|but|rather than|instead of|not|without|compared|similar to|same)\\b|[;:]");
    /** "a semaphore in an operating system": a place, not a condition */
    private static final Pattern PLACE = Pattern.compile("(?i)\\b(?:in|within|inside|on|by|from|across)\\s+(?:(?:an?|the|any|most|modern|computer|your|this|multitasking|concurrent)\\s+)*$");
    private static final Pattern BRACKETS = Pattern.compile("\\([^)]*\\)");
    private static final Pattern IDIOM = Pattern.compile("(?i)\\s+(?:of|by which|whereby|through which)\\b|-\\p{L}");

    private static final String LEARN = "(?:learn|study|understand|start|div(?:e|ing) into|explor|read|us|work with|mov(?:e|ing) (?:on )?to)\\w*";
    private static final String KNOW = "(?:know(?:ledge)?|understand(?:ing)?|learn|stud(?:y|ied)|familiar(?:ity)?|grasp|master)";
    private static final Pattern BEFORE_LEARNING = Pattern.compile("(?i)\\b(?:before|prior to)\\s+(?:you\\s+)?(?:can\\s+)?" + LEARN + "\\s");
    private static final Pattern TO_UNDERSTAND = Pattern.compile("(?i)^\\s*(?:in order )?to (?:fully |really )?(?:understand|learn|study|grasp)\\s");
    private static final Pattern HAVE_TO_KNOW = Pattern.compile("(?i)\\b(?:must|should|need|needs|have to|has to|required|requires|recommended|assum\\w+|first|already)\\b.*?\\b" + KNOW + "\\b|\\b" + KNOW + "\\b.*?\\b(?:required|needed|assumed|recommended|necessary|essential)\\b");
    private static final Pattern IS_PREREQUISITE = Pattern.compile("(?i)\\b(?:is|are)\\s+(?:an?\\s+|the\\s+)?(?:\\w+\\s+)?(?:prerequisites?|foundations?|basis|building blocks?|required|needed|necessary|essential)\\s+(?:for|of|to)\\b");
    private static final Pattern RESTS_ON = Pattern.compile("(?i)(?:(?:is|are)\\s+)?(?:(?:mainly|primarily|usually|typically|commonly)\\s+)?(?:builds? (?:up)?on|(?:achieved|implemented|realized) (?:through|using|with|by)"
            + "|(?:runs?|works?|operates?|sits?|layered) (?:over|on top of)|(?:built|based) (?:up)?on|extends?|presupposes?|relies on|rely on|depends? on"
            + "|requires? (?:an? )?(?:\\w+ )?(?:knowledge|understanding|familiarity))\\b");
    private static final Pattern PREREQUISITES_LIST = Pattern.compile("(?i)^\\s*(?:prerequisites?|pre-requisites?)\\s*(?::|-|–)?\\s+(?=\\S)");

    private PrerequisiteFinder() {}

    /** @param title of the document: what a list of "Prerequisites:" is for */
    public static List<Link> find(String title, List<Passage> passages, List<Concept> concepts) {
        // The longest name first: "deadlock prevention" is no mention of Deadlock
        Map<Concept, Pattern> names = new LinkedHashMap<>();
        concepts.stream().filter(c -> c.name() != null && !c.name().isBlank())
                .sorted(Comparator.comparingInt((Concept c) -> c.name().length()).reversed())
                .forEach(c -> names.put(c, ConceptMatcher.namePattern(c.name())));
        List<Mention> inTitle = title == null ? List.of() : mentions(title, names);
        Concept subject = inTitle.size() == 1 ? inTitle.get(0).concept() : null;

        Map<String, Link> found = new LinkedHashMap<>();
        Set<String> defined = new HashSet<>();
        for (Passage passage : passages) {
            if (passage.text() == null) continue;
            for (String sentence : SENTENCES.split(passage.text().replaceFirst("(?i)(^|\\n)(pre-?requisites?)\\s*\\n+", "$1$2: "))) {
                List<Mention> mentions = mentions(sentence, names);
                if (mentions.isEmpty()) continue;
                stated(sentence, mentions, subject, passage, found);
                defined(sentence, mentions, names.keySet(), passage, found, defined);
            }
        }
        // Two concepts that are explained by each other have no order
        return found.values().stream().filter(l -> {
            Link reverse = found.get(key(l.dependentId(), l.prerequisiteId()));
            return reverse == null || l.stated() && !reverse.stated();
        }).sorted(Comparator.comparing(Link::stated).reversed()).toList();
    }

    private static void stated(String sentence, List<Mention> mentions, Concept subject, Passage passage, Map<String, Link> found) {
        Matcher list = PREREQUISITES_LIST.matcher(sentence);
        if (list.find() && subject != null) {
            for (Mention m : mentions) add(m.concept(), subject, true, sentence, passage, found);
            return;
        }
        Matcher before = BEFORE_LEARNING.matcher(sentence);
        Matcher to = TO_UNDERSTAND.matcher(sentence);
        boolean isBefore = before.find();
        if (isBefore || to.find()) {
            if (!HAVE_TO_KNOW.matcher(sentence).find()) return;
            int from = isBefore ? before.end() : to.end();
            // What is to be learned stands right after the verb. All else in the sentence is to be known first.
            Mention goal = mentions.stream().filter(m -> m.start() >= from && m.start() - from <= 25).findFirst().orElse(null);
            if (goal == null) return;
            for (Mention m : mentions) if (m != goal) add(m.concept(), goal.concept(), true, sentence, passage, found);
            return;
        }
        Mention first = mentions.get(0);
        Matcher is = IS_PREREQUISITE.matcher(sentence).region(afterSubject(first, sentence), sentence.length());
        if (isSubject(first, sentence) && is.lookingAt()) {
            for (Mention m : mentions) if (m.start() >= is.end() && m.start() - is.end() <= 40) add(first.concept(), m.concept(), true, sentence, passage, found);
            return;
        }
        if (mentions.size() < 2 || !isSubject(first, sentence)) return;
        Matcher rests = RESTS_ON.matcher(sentence).region(afterSubject(first, sentence), sentence.length());
        Mention second = mentions.get(1);
        if (rests.lookingAt() && second.start() - rests.end() <= 40 && second.start() >= rests.end()) {
            add(second.concept(), first.concept(), true, sentence, passage, found);
        }
    }

    private static void defined(String sentence, List<Mention> mentions, Set<Concept> all, Passage passage, Map<String, Link> found, Set<String> defined) {
        Matcher verb = VERB.matcher(sentence);
        if (!verb.find() || sentence.strip().endsWith("?")) return;
        Matcher defines = DEFINES.matcher(sentence).region(verb.end(), sentence.length());
        if (!defines.lookingAt()) return;
        int from = defines.end();
        Mention subject = definedConcept(sentence, verb.start(), from, mentions);
        // The first "X is ..." of a document defines X, later ones tell more about it
        if (subject == null || !defined.add(subject.concept().id())) return;
        for (Concept c : all) {
            // Deadlock before Deadlock Detection, Tree before Binary Tree
            if (isPartOfName(c.name(), subject.concept().name()) && Objects.equals(c.domain(), subject.concept().domain())) {
                add(c, subject.concept(), false, sentence, passage, found);
            }
        }
        Matcher stop = NO_CONDITION.matcher(sentence);
        int to = stop.find(from) ? stop.start() : sentence.length();
        for (Mention m : mentions) {
            if (m.start() < from || m.end() > to) continue;
            String between = sentence.substring(from, m.start());
            if (between.split("\\s+").length > MAX_DEFINITION_WORDS || PLACE.matcher(between).find()) continue;
            // "the process of organizing data" is no Process
            if (IDIOM.matcher(sentence).region(m.end(), sentence.length()).lookingAt()) continue;
            // Words such as "class" or "process" mean something else in another subject
            if (!Objects.equals(m.concept().domain(), subject.concept().domain())) continue;
            add(m.concept(), subject.concept(), false, sentence, passage, found);
        }
    }

    /** What stands before the verb: "A thread", "Process synchronization", "Inheritance in Java", but not "Deadlock recovery". */
    private static Mention definedConcept(String sentence, int verb, int definition, List<Mention> mentions) {
        String phrase = SUBJECT_TAIL.matcher(BRACKETS.matcher(sentence.substring(0, verb)).replaceAll(m -> " ".repeat(m.group().length()))).replaceFirst("").stripTrailing();
        // "A binary search tree (BST) is ..." defines BST
        for (Mention m : mentions) {
            if (m.end() < verb && sentence.charAt(m.start() - (m.start() > 0 ? 1 : 0)) == '(' && sentence.charAt(m.end()) == ')') return m;
        }
        List<Mention> named = mentions.stream().filter(m -> m.end() <= phrase.length()).toList();
        if (named.isEmpty() || !isSubject(named.get(0), sentence)) return null;
        Mention last = named.get(named.size() - 1);
        if (last.end() != phrase.length()) return null;
        if (named.size() == 1) return last;
        if (named.size() > 2 || !sentence.substring(named.get(0).end(), last.start()).isBlank()) return null;
        // "A NoSQL database is a database that ..." defines NoSQL, "Process synchronization is ..." Synchronization
        boolean isKind = mentions.stream().anyMatch(m -> m.start() >= definition && m.concept().equals(last.concept()));
        return isKind ? named.get(0) : last;
    }

    private static boolean isPartOfName(String part, String name) {
        String p = part.toLowerCase(Locale.ROOT), n = name.toLowerCase(Locale.ROOT);
        return n.startsWith(p + " ") || n.endsWith(" " + p);
    }

    private static void add(Concept prerequisite, Concept dependent, boolean stated, String sentence, Passage passage, Map<String, Link> found) {
        if (prerequisite.id().equals(dependent.id())) return;
        String evidence = sentence.replaceAll("\\s+", " ").trim();
        if (evidence.length() > MAX_EVIDENCE) evidence = evidence.substring(0, MAX_EVIDENCE - 1) + "…";
        Link link = new Link(prerequisite.id(), dependent.id(), stated, evidence, passage.id());
        found.merge(key(link.prerequisiteId(), link.dependentId()), link, (old, now) -> now.stated() && !old.stated() ? now : old);
    }

    private static boolean isSubject(Mention m, String sentence) {
        Matcher lead = SUBJECT_LEAD.matcher(sentence).region(0, m.start());
        return lead.matches();
    }

    private static int afterSubject(Mention m, String sentence) {
        Matcher rest = AFTER_SUBJECT.matcher(sentence).region(m.end(), sentence.length());
        return rest.lookingAt() ? rest.end() : m.end();
    }

    /** What a text names, in the order of the text. */
    private static List<Mention> mentions(String text, Map<Concept, Pattern> names) {
        List<Mention> mentions = new ArrayList<>();
        StringBuilder rest = new StringBuilder(text);
        names.forEach((concept, name) -> {
            Matcher m = name.matcher(rest);
            while (m.find()) {
                mentions.add(new Mention(concept, m.start(), m.end()));
                for (int i = m.start(); i < m.end(); i++) rest.setCharAt(i, '\u0001');
                m.reset(rest);
            }
        });
        mentions.sort(Comparator.comparingInt(Mention::start));
        return mentions;
    }

    private static String key(String prerequisite, String dependent) {
        return prerequisite + "->" + dependent;
    }
}
