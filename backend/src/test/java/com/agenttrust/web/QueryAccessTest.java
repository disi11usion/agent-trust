package com.agenttrust.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class QueryAccessTest {
    @TempDir
    Path directory;

    @Test
    void rotatingOrLosingOneTokenDoesNotDisableTheOther() throws Exception {
        var filter = new QueryAccess(directory.toString());
        for (var role : java.util.List.of("business", "trace")) {
            var healthy = directory.resolve(role);
            var other = directory.resolve(role.equals("trace") ? "business" : "trace");
            Files.writeString(healthy, "a".repeat(64));
            Files.deleteIfExists(other);
            assertEquals(204, read(filter, "a"));
            assertEquals(503, read(filter, "b"));
            Files.writeString(other, "invalid");
            assertEquals(204, read(filter, "a"));
            assertEquals(503, read(filter, "b"));
            Files.writeString(other, "b".repeat(64));
            assertEquals(204, read(filter, "b"));
            Files.writeString(other, "c".repeat(64));
            assertEquals(401, read(filter, "b"));
            assertEquals(204, read(filter, "c"));
            assertEquals(204, read(filter, "a"));
        }
    }

    private static int read(QueryAccess filter, String digit) throws Exception {
        var request = new MockHttpServletRequest("GET", "/v1/query/tasks");
        request.addHeader("Authorization", "Bearer " + digit.repeat(64));
        request.addHeader("X-Subject", "0".repeat(64));
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (_, _) -> response.setStatus(204));
        return response.getStatus();
    }
}
