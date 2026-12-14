package com.agentflow.llm;

import com.agentflow.config.LlmProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleChatModelTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldSendBearerTokenAndParseResponse() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = ("{\"model\":\"test-model\",\"choices\":[{\"message\":{\"role\":\"assistant\","
                    + "\"content\":\"=== FILE: ok.txt ===\\nhi\\n=== END FILE ===\"},\"finish_reason\":\"stop\"}],"
                    + "\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":34}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        int port = server.getAddress().getPort();

        LlmProperties props = new LlmProperties();
        props.setProvider("openai");
        props.setBaseUrl("http://127.0.0.1:" + port + "/v1");
        props.setApiKey("sk-test");
        props.setModel("test-model");
        props.setTimeoutSeconds(10);

        OpenAiCompatibleChatModel model = new OpenAiCompatibleChatModel(props);
        ChatResponse resp = model.chat(ChatRequest.of(
                List.of(ChatMessage.system("sys"), ChatMessage.user("hi")), Map.of("stage", "TESTING")));

        assertEquals("Bearer sk-test", auth.get());
        assertEquals("/v1/chat/completions", path.get());
        assertTrue(body.get().contains("\"model\":\"test-model\""));
        assertTrue(body.get().contains("\"role\":\"system\""));
        assertTrue(resp.content().contains("=== FILE: ok.txt ==="));
        assertEquals(12, resp.promptTokens());
        assertEquals(34, resp.completionTokens());
        assertEquals("stop", resp.finishReason());
    }

    @Test
    void shouldThrowLlmExceptionOnHttpError() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] resp = "{\"error\":\"invalid api key\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();

        LlmProperties props = new LlmProperties();
        props.setProvider("openai");
        props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        props.setApiKey("bad");
        props.setModel("m");

        OpenAiCompatibleChatModel model = new OpenAiCompatibleChatModel(props);
        LlmException ex = assertThrows(LlmException.class,
                () -> model.chat(ChatRequest.of(List.of(ChatMessage.user("hi")), Map.of())));
        assertTrue(ex.getMessage().contains("401"));
    }

    @Test
    void shouldResolveEndpointVariants() {
        assertEquals("https://api.deepseek.com/v1/chat/completions",
                OpenAiCompatibleChatModel.resolveEndpoint("https://api.deepseek.com/v1/"));
        assertEquals("https://x.com/chat/completions",
                OpenAiCompatibleChatModel.resolveEndpoint("https://x.com/chat/completions"));
        assertEquals("https://x.com/v1/chat/completions",
                OpenAiCompatibleChatModel.resolveEndpoint("https://x.com/v1"));
    }
}
