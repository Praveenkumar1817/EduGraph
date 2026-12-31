package com.project.knowledgegraph.learning.service;

import java.util.*;

/**
 * Puts concepts in an order in which every prerequisite comes before what depends on it. A cycle is broken at its
 * least certain relation.
 */
public final class PrerequisiteOrder {

    public record Edge(String from, String to, double confidence) {}

    /** @param edges the relations that were kept */
    public record Result(List<String> order, List<Edge> edges, int cyclesBroken) {}

    private PrerequisiteOrder() {}

    /** @param next which of the concepts that could come next does; relations with other concepts are ignored */
    public static Result of(Collection<String> ids, Collection<Edge> relations, Comparator<String> next) {
        Set<String> nodes = new LinkedHashSet<>(ids);
        List<Edge> edges = new ArrayList<>(relations.stream()
                .filter(e -> nodes.contains(e.from()) && nodes.contains(e.to())).toList());
        int cyclesBroken = 0;
        for (List<Edge> cycle = findCycle(nodes, edges); !cycle.isEmpty(); cycle = findCycle(nodes, edges)) {
            edges.remove(Collections.min(cycle, Comparator.comparingDouble(Edge::confidence)));
            cyclesBroken++;
        }

        Map<String, List<String>> dependents = new HashMap<>();
        Map<String, Integer> open = new LinkedHashMap<>();
        nodes.forEach(id -> open.put(id, 0));
        for (Edge e : edges) {
            dependents.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e.to());
            open.merge(e.to(), 1, Integer::sum);
        }

        PriorityQueue<String> ready = new PriorityQueue<>(next);
        open.forEach((id, count) -> { if (count == 0) ready.add(id); });
        List<String> order = new ArrayList<>();
        while (!ready.isEmpty()) {
            String id = ready.poll();
            order.add(id);
            for (String dependent : dependents.getOrDefault(id, List.of())) {
                if (open.merge(dependent, -1, Integer::sum) == 0) ready.add(dependent);
            }
        }
        return new Result(order, List.copyOf(edges), cyclesBroken);
    }

    private static List<Edge> findCycle(Set<String> nodes, List<Edge> edges) {
        Map<String, List<Edge>> outgoing = new HashMap<>();
        for (Edge e : edges) outgoing.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(e);
        Map<String, Integer> color = new HashMap<>(); // absent = unvisited, 1 = visiting, 2 = done
        Map<String, Edge> reachedBy = new HashMap<>();
        for (String node : nodes) {
            if (!color.containsKey(node)) {
                List<Edge> found = visit(node, outgoing, color, reachedBy);
                if (!found.isEmpty()) return found;
            }
        }
        return List.of();
    }

    private static List<Edge> visit(
            String node, Map<String, List<Edge>> outgoing, Map<String, Integer> color, Map<String, Edge> reachedBy) {
        color.put(node, 1);
        for (Edge e : outgoing.getOrDefault(node, List.of())) {
            int state = color.getOrDefault(e.to(), 0);
            if (state == 1) {
                List<Edge> cycle = new ArrayList<>(List.of(e));
                for (String at = node; !at.equals(e.to()) && reachedBy.containsKey(at); at = reachedBy.get(at).from()) {
                    cycle.add(reachedBy.get(at));
                }
                return cycle;
            }
            if (state == 0) {
                reachedBy.put(e.to(), e);
                List<Edge> found = visit(e.to(), outgoing, color, reachedBy);
                if (!found.isEmpty()) return found;
            }
        }
        color.put(node, 2);
        return List.of();
    }
}
