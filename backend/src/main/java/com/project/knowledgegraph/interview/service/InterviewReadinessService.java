package com.project.knowledgegraph.interview.service;

import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.interview.domain.RoleProfile;
import com.project.knowledgegraph.interview.domain.RoleProfile.DomainWeight;
import com.project.knowledgegraph.interview.domain.RoleProfile.Priority;
import com.project.knowledgegraph.interview.domain.RoleProfileRegistry;
import com.project.knowledgegraph.interview.dto.RoleReadiness;
import com.project.knowledgegraph.interview.dto.RoleReadiness.*;
import com.project.knowledgegraph.learning.dto.ConceptLearningState;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.learning.service.PrerequisiteOrder;
import com.project.knowledgegraph.learning.service.PrerequisiteOrder.Edge;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * How ready a student is for a role, and what to learn first. It reads the mastery and review states that all other
 * features write, and changes nothing.
 */
@Service
public class InterviewReadinessService {

    private static final double MASTERY_SHARE = 0.70;
    private static final double RECALL_SHARE = 0.30;
    /** What a concept without any answer counts: the assumed mastery, and nothing for a memory nobody has tested. */
    private static final double UNPROVEN_READINESS = MASTERY_SHARE * CognitiveStateService.P_INIT;

    // Below these a concept is a gap, as in GapDiagnosisService
    private static final double MIN_MASTERY = 0.70;
    private static final double MIN_RECALL = 0.80;
    private static final double MASTERED = 0.85;

    private static final int NAMES_IN_REASON = 3;

    private final RoleProfileRegistry roles;
    private final CognitiveStateService cognitiveStateService;
    private final LearningMemoryService memoryService;
    private final Neo4jClient neo4jClient;

    public InterviewReadinessService(RoleProfileRegistry roles, CognitiveStateService cognitiveStateService,
                                     LearningMemoryService memoryService, Neo4jClient neo4jClient) {
        this.roles = roles;
        this.cognitiveStateService = cognitiveStateService;
        this.memoryService = memoryService;
        this.neo4jClient = neo4jClient;
    }

    /**
     * A concept with everything known about it.
     *
     * @param subject  the part of the role it belongs to; null for a prerequisite from outside the role
     * @param mastery  null if the student was never assessed on it; so is recall
     */
    private record Node(String id, String name, String domain, DomainWeight subject, int passages, Set<String> resources,
                        Double mastery, Double recall, int misconceptions) {

        boolean reviewed() {
            return mastery != null;
        }

        /**
         * Any answer, even a wrong one, makes the last review recent. Recall therefore counts only once there is
         * something right to recall, or a wrong answer would raise the readiness.
         */
        double readiness() {
            if (!reviewed()) return UNPROVEN_READINESS;
            boolean nothingToRecall = misconceptions > 0 || mastery <= CognitiveStateService.P_INIT;
            return MASTERY_SHARE * mastery + (nothingToRecall ? 0 : RECALL_SHARE * recall);
        }

        ConceptStatus status() {
            if (!reviewed()) return ConceptStatus.INSUFFICIENT_EVIDENCE;
            if (mastery < MIN_MASTERY) return ConceptStatus.WEAK;
            if (recall < MIN_RECALL) return ConceptStatus.FADING;
            return mastery >= MASTERED ? ConceptStatus.MASTERED : ConceptStatus.DEVELOPING;
        }

        boolean isGap() {
            return misconceptions > 0
                    || Set.of(ConceptStatus.INSUFFICIENT_EVIDENCE, ConceptStatus.WEAK, ConceptStatus.FADING).contains(status());
        }

        boolean hasMaterial() {
            return passages > 0;
        }
    }

    /** @throws IllegalArgumentException if there is no such role */
    public RoleReadiness assess(String userId, String roleId, String targetCompany) {
        RoleProfile role = roles.get(roleId);
        Map<DomainWeight, List<String>> graphDomains = matchDomains(role);
        Map<String, Node> nodes = loadConcepts(userId, graphDomains);

        List<Domain> domains = role.domainWeights().stream().map(w -> assessDomain(w, graphDomains.get(w), nodes.values().stream()
                .filter(n -> w.equals(n.subject())).toList())).toList();

        double assessedWeight = 0, weighted = 0, covered = 0;
        for (Domain d : domains) {
            if (d.readinessPct() != null) {
                assessedWeight += d.weight();
                weighted += d.weight() * d.readinessPct();
            }
            if (d.totalConcepts() > 0) covered += d.weight() * (d.totalConcepts() - d.uncovered()) / d.totalConcepts();
        }
        Set<String> knockouts = domains.stream().filter(d -> d.floorStatus() == FloorStatus.BELOW_FLOOR)
                .map(Domain::domain).collect(Collectors.toCollection(LinkedHashSet::new));
        List<ConceptOption> options = nodes.values().stream().filter(n -> n.subject() != null)
                .sorted(Comparator.comparing(Node::domain).thenComparing(Node::name))
                .map(n -> new ConceptOption(n.id(), n.name(), n.domain(), wholePct(n.mastery()), n.hasMaterial())).toList();
        return new RoleReadiness(role.roleId(), role.title(), targetCompany,
                assessedWeight > 0 ? oneDecimal(weighted / assessedWeight) : null,
                pct(assessedWeight), pct(covered), List.copyOf(knockouts), domains, findGaps(role, nodes, knockouts), options);
    }

    // --- the graph --------------------------------------------------------------------------------

    /** The names that the domains of a role have in the graph. A graph domain belongs to one part of a role only. */
    private Map<DomainWeight, List<String>> matchDomains(RoleProfile role) {
        List<String> existing = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE coalesce(c.status, 'VERIFIED') = 'VERIFIED' AND c.domain IS NOT NULL
                RETURN DISTINCT c.domain AS domain
                """).fetch().all().stream().map(r -> String.valueOf(r.get("domain"))).sorted().toList();
        Map<DomainWeight, List<String>> matched = new LinkedHashMap<>();
        role.domainWeights().forEach(w -> matched.put(w, new ArrayList<>()));
        for (String domain : existing) {
            role.domainWeights().stream().filter(w -> w.covers(domain)).findFirst().ifPresent(w -> matched.get(w).add(domain));
        }
        return matched;
    }

    /** The concepts of the role and everything they build on. */
    private Map<String, Node> loadConcepts(String userId, Map<DomainWeight, List<String>> graphDomains) {
        Map<String, DomainWeight> subjects = new HashMap<>();
        graphDomains.forEach((subject, names) -> names.forEach(name -> subjects.put(name, subject)));
        Map<String, Node> nodes = new LinkedHashMap<>();
        if (subjects.isEmpty()) return nodes;

        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE coalesce(c.status, 'VERIFIED') = 'VERIFIED' AND c.domain IN $domains
                OPTIONAL MATCH (pre:Concept)-[:PREREQUISITE_OF*1..6]->(c)
                WHERE coalesce(pre.status, 'VERIFIED') = 'VERIFIED'
                WITH collect(DISTINCT c) + collect(DISTINCT pre) AS concepts
                UNWIND concepts AS c
                WITH DISTINCT c
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       COUNT { (ch:Chunk)-[:MENTIONS]->(c) WHERE trim(coalesce(ch.content, '')) <> '' } AS passages,
                       COLLECT { MATCH (r:Resource)-[:COVERS]->(c) RETURN DISTINCT r.id } AS coveredBy,
                       COLLECT { MATCH (ch:Chunk)-[:MENTIONS]->(c) RETURN DISTINCT ch.resourceId } AS mentionedIn
                ORDER BY id
                """)
                .bind(List.copyOf(subjects.keySet())).to("domains")
                .fetch().all();
        Map<String, ConceptLearningState> states = cognitiveStateService.findStates(userId);
        Map<String, Integer> misconceptions = memoryService.countOpenMisconceptions(userId);
        for (Map<String, Object> row : rows) {
            String id = String.valueOf(row.get("id"));
            String domain = String.valueOf(row.get("domain"));
            ConceptLearningState state = states.getOrDefault(id, ConceptLearningState.UNKNOWN);
            boolean reviewed = state.learningState() == ConceptLearningState.Status.REVIEWED && state.pMastery() != null;
            nodes.put(id, new Node(id, String.valueOf(row.get("name")), domain, subjects.get(domain),
                    ((Number) row.get("passages")).intValue(),
                    Stream.of(row.get("coveredBy"), row.get("mentionedIn")).flatMap(ids -> ((Collection<?>) ids).stream())
                            .filter(Objects::nonNull).map(String::valueOf).collect(Collectors.toSet()),
                    reviewed ? state.pMastery() : null,
                    reviewed ? CognitiveStateService.computeRetrievability(
                            state.stability() == null ? 1.0 : state.stability(), state.lastReviewedAt()) : null,
                    misconceptions.getOrDefault(id, 0)));
        }
        return nodes;
    }

    // --- domains ----------------------------------------------------------------------------------

    private static Domain assessDomain(DomainWeight w, List<String> graphDomains, List<Node> concepts) {
        Map<ConceptStatus, Long> counts = concepts.stream().collect(Collectors.groupingBy(Node::status, Collectors.counting()));
        List<Node> reviewed = concepts.stream().filter(Node::reviewed).toList();
        int resources = (int) concepts.stream().flatMap(n -> n.resources().stream()).distinct().count();
        boolean noMaterial = concepts.isEmpty() || resources == 0;

        // Without material and without answers, 0% or 14% would say something about the student that nobody knows.
        Double readiness = noMaterial && reviewed.isEmpty() ? null
                : pct(concepts.stream().mapToDouble(Node::readiness).average().orElseThrow());
        DomainStatus status = noMaterial ? DomainStatus.NO_MATERIAL_YET
                : reviewed.isEmpty() ? DomainStatus.INSUFFICIENT_EVIDENCE : DomainStatus.ASSESSED;
        double floorPct = pct(w.minReadinessFloor());
        FloorStatus floor = w.priority() != Priority.MUST_HAVE ? FloorStatus.NONE
                : readiness == null ? FloorStatus.NOT_ASSESSED
                : readiness < floorPct ? FloorStatus.BELOW_FLOOR : FloorStatus.MET;
        return new Domain(w.domain(), graphDomains, w.weight(), w.priority(), floorPct, status, floor, readiness,
                reviewed.isEmpty() ? null : pct(reviewed.stream().mapToDouble(Node::mastery).average().orElseThrow()),
                reviewed.isEmpty() ? null : pct(reviewed.stream().mapToDouble(Node::recall).average().orElseThrow()),
                concepts.size(),
                counts.getOrDefault(ConceptStatus.MASTERED, 0L).intValue(),
                counts.getOrDefault(ConceptStatus.DEVELOPING, 0L).intValue(),
                counts.getOrDefault(ConceptStatus.WEAK, 0L).intValue(),
                counts.getOrDefault(ConceptStatus.FADING, 0L).intValue(),
                counts.getOrDefault(ConceptStatus.INSUFFICIENT_EVIDENCE, 0L).intValue(),
                (int) concepts.stream().filter(n -> !n.hasMaterial()).count(),
                resources);
    }

    // --- gaps -------------------------------------------------------------------------------------

    /**
     * The gaps in the order to close them. All concepts are sorted, not only the gaps, because a gap can depend on
     * another one through a concept that is mastered.
     */
    private List<Gap> findGaps(RoleProfile role, Map<String, Node> nodes, Set<String> knockouts) {
        if (nodes.values().stream().noneMatch(Node::isGap)) return List.of();
        List<Edge> relations = neo4jClient.query("""
                MATCH (a:Concept)-[r:PREREQUISITE_OF]->(b:Concept)
                WHERE a.id IN $ids AND b.id IN $ids
                RETURN a.id AS src, b.id AS dst, coalesce(r.relationConfidence, 0.9) AS conf
                """)
                .bind(List.copyOf(nodes.keySet())).to("ids")
                .fetch().all().stream()
                .map(r -> new Edge(String.valueOf(r.get("src")), String.valueOf(r.get("dst")), ((Number) r.get("conf")).doubleValue()))
                .toList();
        // Without its cycles, so that no concept blocks itself
        List<Edge> edges = PrerequisiteOrder.of(nodes.keySet(), relations, Comparator.naturalOrder()).edges();
        Map<String, List<String>> dependents = edges.stream()
                .collect(Collectors.groupingBy(Edge::from, Collectors.mapping(Edge::to, Collectors.toList())));
        Map<String, List<String>> prerequisites = edges.stream()
                .collect(Collectors.groupingBy(Edge::to, Collectors.mapping(Edge::from, Collectors.toList())));

        Map<String, List<Node>> unlocks = new HashMap<>();
        Map<String, Double> weights = new HashMap<>();
        for (Node n : nodes.values()) {
            List<Node> ofRole = reachable(n.id(), dependents, nodes, d -> d.subject() != null);
            unlocks.put(n.id(), ofRole);
            // A prerequisite from outside the role matters as much as what it is needed for.
            weights.put(n.id(), n.subject() != null ? n.subject().weight()
                    : ofRole.stream().mapToDouble(d -> d.subject().weight()).max().orElse(0));
        }
        Comparator<Node> next = Comparator.comparing(Node::isGap) // what is no gap must not hold up the gaps behind it
                .thenComparing(n -> weights.get(n.id()) * unlocks.get(n.id()).size(), Comparator.reverseOrder())
                .thenComparing(n -> weights.get(n.id()), Comparator.reverseOrder())
                .thenComparing(Node::hasMaterial, Comparator.reverseOrder())
                .thenComparing(Node::readiness)
                .thenComparing(Node::name);

        List<Gap> gaps = new ArrayList<>();
        for (String id : PrerequisiteOrder.of(nodes.keySet(), edges, Comparator.comparing(nodes::get, next)).order()) {
            Node n = nodes.get(id);
            if (!n.isGap()) continue;
            List<Node> blocked = unlocks.get(id);
            List<Node> first = reachable(id, prerequisites, nodes, Node::isGap);
            Position position = !first.isEmpty() ? Position.DEPENDENT
                    : blocked.stream().anyMatch(Node::isGap) ? Position.FOUNDATION : Position.STANDALONE;
            List<String> reasons = reasons(role, n, blocked, knockouts);
            String reason = String.join("; ", reasons);
            gaps.add(new Gap(gaps.size() + 1, id, n.name(), n.domain(), n.status(), wholePct(n.mastery()), wholePct(n.recall()),
                    n.misconceptions(), blocked.size(), blocked.stream().map(Node::name).toList(), position,
                    first.stream().map(Node::name).toList(), n.hasMaterial(),
                    reason.substring(0, 1).toUpperCase(Locale.ROOT) + reason.substring(1), reasons));
        }
        return gaps;
    }

    /** Everything that can be reached over the edges, nearest first, as far as it is wanted. */
    private static List<Node> reachable(
            String start, Map<String, List<String>> edges, Map<String, Node> nodes, Predicate<Node> wanted) {
        Set<String> seen = new LinkedHashSet<>(edges.getOrDefault(start, List.of()));
        Deque<String> open = new ArrayDeque<>(seen);
        while (!open.isEmpty()) {
            for (String id : edges.getOrDefault(open.poll(), List.of())) {
                if (seen.add(id)) open.add(id);
            }
        }
        return seen.stream().map(nodes::get).filter(wanted).toList();
    }

    private static List<String> reasons(RoleProfile role, Node n, List<Node> blocked, Set<String> knockouts) {
        List<String> reasons = new ArrayList<>();
        if (!blocked.isEmpty()) {
            reasons.add("blocks " + blocked.size() + " downstream " + role.title() + (blocked.size() == 1 ? " concept (" : " concepts (")
                    + blocked.stream().limit(NAMES_IN_REASON).map(Node::name).collect(Collectors.joining(", "))
                    + (blocked.size() > NAMES_IN_REASON ? ", …)" : ")"));
        }
        if (!n.reviewed()) reasons.add("not tested yet");
        else if (n.mastery() < MIN_MASTERY) reasons.add("mastery " + wholePct(n.mastery()) + "%");
        else if (n.recall() < MIN_RECALL) reasons.add("recall down to " + wholePct(n.recall()) + "%");
        if (n.misconceptions() > 0) {
            reasons.add(n.misconceptions() + (n.misconceptions() == 1 ? " active misconception" : " active misconceptions")
                    + " from earlier answers");
        }
        if (n.subject() != null && knockouts.contains(n.subject().domain())) {
            reasons.add("must-have domain below " + wholePct(n.subject().minReadinessFloor()) + "% floor");
        }
        return reasons;
    }

    // --- numbers ----------------------------------------------------------------------------------

    static double oneDecimal(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static double pct(double share) {
        return oneDecimal(share * 100.0);
    }

    static Integer wholePct(Double share) {
        return share == null ? null : (int) Math.round(share * 100.0);
    }
}
