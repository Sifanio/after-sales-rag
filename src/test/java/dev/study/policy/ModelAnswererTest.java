package dev.study.policy;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ModelAnswererTest {
    private final PolicySearch.Clause clause = new PolicySearch.Clause(
            "uk-v2-return", "UK", "v2", LocalDate.parse("2026-07-01"), LocalDate.parse("2027-01-01"),
            "样例", 1, "普通退货期限 30 天。", List.of("退货"));

    @Test
    void rejectsCitationsOutsideRetrievedEvidence() throws Exception {
        var answerer = new ModelAnswerer(new JsonMapper(), "", "", "", "");
        var output = answerer.validate("""
                {"status":"ANSWERED","answer":"示例","citationIds":["foreign-clause"]}
                """, List.of(clause));
        assertThat(output).isEmpty();
    }

    @Test
    void acceptsModelResponseFromLocalMock() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var mapper = JsonMapper.builder().findAndAddModules().build();
        server.createContext("/v1/chat/completions", exchange -> {
            var reply = mapper.createObjectNode();
            reply.putArray("choices").addObject().putObject("message").put("content", """
                    {"status":"ANSWERED","answer":"普通退货期限为 30 天。","citationIds":["uk-v2-return"]}
                    """);
            byte[] bytes = reply.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        try {
            var answerer = new ModelAnswerer(mapper, "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                    "test-model", "", "");
            var result = answerer.answer(new PolicyController.Question("UK", LocalDate.parse("2026-07-01"),
                    "多久内能退货？"), List.of(clause)).orElseThrow();
            assertThat(result.status()).isEqualTo("ANSWERED");
            assertThat(result.citations()).containsExactly(clause);
        } finally {
            server.stop(0);
        }
    }
}
