package com.project.knowledgegraph.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class RoleGuardInterceptorTest {

    private static final String SECRET = "unit-test-secret-that-is-32-bytes-long!";
    private final TokenService tokens = new TokenService(SECRET, Duration.ofHours(1), true);

    private record Outcome(int status, AuthPrincipal principal) {}

    private Outcome call(boolean demoMode, Role required, String... headers) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        for (int i = 0; i < headers.length; i += 2) req.addHeader(headers[i], headers[i + 1]);
        MockHttpServletResponse res = new MockHttpServletResponse();
        boolean admitted = new RoleGuardInterceptor(new PrincipalResolver(tokens, demoMode), new ObjectMapper(), required)
                .preHandle(req, res, new Object());
        assertEquals(admitted, res.getStatus() == 200);
        return new Outcome(res.getStatus(), (AuthPrincipal) req.getAttribute(AuthPrincipal.REQUEST_ATTRIBUTE));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void demoModeWithoutHeadersActsAsDefaultUserOnBothPortals() throws Exception {
        assertEquals("default-user", call(true, Role.STUDENT).principal().userId());
        assertEquals("default-user", call(true, Role.FACULTY).principal().userId());
        assertEquals(200, call(true, Role.FACULTY, "X-User-Id", "default-user").status());
    }

    @Test
    void demoModeSeparatesNamedStudentsAndFaculty() throws Exception {
        assertEquals("student-a", call(true, Role.STUDENT, "X-User-Id", "student-a").principal().userId());
        assertEquals(403, call(true, Role.FACULTY, "X-User-Id", "student-a").status());
        assertEquals(200, call(true, Role.FACULTY, "X-User-Id", "prof", "X-User-Role", "faculty").status());
        assertEquals(403, call(true, Role.STUDENT, "X-User-Id", "prof", "X-User-Role", "FACULTY").status());
        assertEquals(400, call(true, Role.STUDENT, "X-User-Id", "prof", "X-User-Role", "root").status());
        assertEquals(400, call(true, Role.STUDENT, "X-User-Id", "a b|c").status());
        assertEquals(400, call(true, Role.STUDENT, "X-User-Id", "x".repeat(65)).status());
    }

    @Test
    void tokenIsAuthoritativeInBothModes() throws Exception {
        String student = bearer(tokens.issue("student-a", Role.STUDENT));
        String faculty = bearer(tokens.issue("prof", Role.FACULTY));
        for (boolean demo : new boolean[]{true, false}) {
            assertEquals("student-a", call(demo, Role.STUDENT, "Authorization", student).principal().userId());
            assertEquals(403, call(demo, Role.FACULTY, "Authorization", student).status());
            assertEquals(403, call(demo, Role.FACULTY, "Authorization", student, "X-User-Role", "FACULTY").status());
            assertEquals(403, call(demo, Role.STUDENT, "Authorization", student, "X-User-Id", "student-b").status());
            assertEquals(200, call(demo, Role.FACULTY, "Authorization", faculty).status());
        }
    }

    @Test
    void strictModeRequiresAToken() throws Exception {
        assertEquals(401, call(false, Role.STUDENT).status());
        assertEquals(401, call(false, Role.STUDENT, "X-User-Id", "default-user").status());
        assertEquals(401, call(false, Role.FACULTY, "X-User-Id", "prof", "X-User-Role", "FACULTY").status());
    }

    @Test
    void badTokensAreRejectedEvenInDemoMode() throws Exception {
        String valid = tokens.issue("student-a", Role.STUDENT);
        String forgedBody = tokens.issue("student-a", Role.FACULTY).split("\\.")[0] + "." + valid.split("\\.")[1];
        String otherKey = new TokenService("another-secret-that-is-32-bytes-long!!", Duration.ofHours(1), false)
                .issue("student-a", Role.STUDENT);
        String expired = tokens.issue("student-a", Role.STUDENT, Instant.now().minusSeconds(1));
        for (String bad : new String[]{forgedBody, otherKey, expired, "garbage", "a.b", "", "%%.%%"}) {
            assertEquals(401, call(true, Role.STUDENT, "Authorization", bearer(bad)).status(), bad);
        }
        assertEquals(401, call(true, Role.STUDENT, "Authorization", "Basic abc").status());
    }

    @Test
    void strictModeRefusesToStartWithoutAStrongSecret() {
        assertThrows(IllegalStateException.class, () -> new TokenService("", Duration.ofHours(1), false));
        assertThrows(IllegalStateException.class, () -> new TokenService("short", Duration.ofHours(1), true));
    }
}
