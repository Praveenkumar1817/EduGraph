package com.project.knowledgegraph.interview.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** What interviews for one technical role ask about, and how much each subject matters. */
public record RoleProfile(
        String roleId,
        String title,
        String description,
        List<String> typicalInterviewRounds,
        List<DomainWeight> domainWeights) {

    public enum Priority { MUST_HAVE, HIGH, MEDIUM }

    /**
     * @param domain            the subject, as shown to the student
     * @param aliases           the names it can have in the graph, see {@link #covers}
     * @param weight            its share of the role; the shares of a role add up to 1
     * @param minReadinessFloor the readiness below which a must-have subject is a knockout; 0 if there is none
     */
    public record DomainWeight(String domain, List<String> aliases, double weight, Priority priority, double minReadinessFloor) {

        /**
         * Whether a domain of the graph is this subject. Names are compared by their words, without case and
         * punctuation. An acronym or a name of several words may also be a part: "OS" covers "CS3401 OS Lab". A single
         * ordinary word has to be the whole name, as "Networks" must not cover "Neural Networks".
         */
        public boolean covers(String graphDomain) {
            String name = words(graphDomain);
            return aliases.stream().anyMatch(alias -> {
                String wanted = words(alias);
                boolean distinctive = alias.contains(" ") || alias.equals(alias.toUpperCase(Locale.ROOT));
                return distinctive ? name.contains(wanted) : name.equals(wanted);
            });
        }

        /** The words, with a space around each and in the singular: "Operating Systems" is " operating system ". */
        private static String words(String text) {
            if (text == null) return "";
            StringBuilder out = new StringBuilder(" ");
            Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}+#]+"))
                    .filter(w -> !w.isEmpty())
                    .map(w -> w.length() > 4 && w.endsWith("s") && !w.endsWith("ss") ? w.substring(0, w.length() - 1) : w)
                    .forEach(w -> out.append(w).append(' '));
            return out.toString();
        }
    }
}
