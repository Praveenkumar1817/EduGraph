package com.project.knowledgegraph.testsupport;

import org.mockito.Mockito;
import org.mockito.stubbing.Answer;
import org.springframework.data.neo4j.core.Neo4jClient;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Neo4jClient whose {@code query(..).bind(..).to(..).fetch()} chain is answered by a function of the Cypher text and
 * its parameters. It does not interpret Cypher: query semantics are covered by {@code GraphQueryScopingIT}.
 */
public final class StubNeo4jClient {

    private StubNeo4jClient() {}

    public static Neo4jClient answering(BiFunction<String, Map<String, Object>, List<Map<String, Object>>> rows) {
        return Mockito.mock(Neo4jClient.class, call -> "query".equals(call.getMethod().getName())
                ? spec(call.getArgument(0), rows)
                : Mockito.RETURNS_DEFAULTS.answer(call));
    }

    private static Neo4jClient.UnboundRunnableSpec spec(
            String cypher, BiFunction<String, Map<String, Object>, List<Map<String, Object>>> rows) {
        Map<String, Object> params = new HashMap<>();
        Answer<Object> answer = call -> switch (call.getMethod().getName()) {
            case "bind" -> {
                Object value = call.getArgument(0);
                Object spec = call.getMock();
                yield Mockito.mock(Neo4jClient.OngoingBindSpec.class, to -> {
                    params.put(to.getArgument(0), value);
                    return spec;
                });
            }
            case "fetch" -> Mockito.mock(Neo4jClient.RecordFetchSpec.class, fetch -> {
                Collection<Map<String, Object>> result = rows.apply(cypher, params);
                return "all".equals(fetch.getMethod().getName()) ? result : result.stream().findFirst();
            });
            default -> Mockito.RETURNS_DEFAULTS.answer(call);
        };
        return Mockito.mock(Neo4jClient.UnboundRunnableSpec.class, answer);
    }
}
