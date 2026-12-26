package com.steve.ai.llm;

import com.google.gson.JsonParser;
import com.steve.ai.llm.async.AsyncGeminiClient;
import com.steve.ai.llm.async.AsyncGroqClient;
import com.steve.ai.llm.async.AsyncLLMClient;
import com.steve.ai.llm.async.AsyncOpenAIClient;
import com.steve.ai.llm.async.LLMException;
import com.steve.ai.llm.async.LLMResponse;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AsyncLLMClientConfigurationTest {

    @Test
    void openAIClientFailsFastWhenApiKeyIsMissing() {
        assertMissingKeyFailure(new AsyncOpenAIClient("", "gpt-4o-mini", 1000, 0.2), "openai");
    }

    @Test
    void groqClientFailsFastWhenApiKeyIsMissing() {
        assertMissingKeyFailure(new AsyncGroqClient("   ", "llama-3.1-8b-instant", 500, 0.2), "groq");
    }

    @Test
    void geminiClientFailsFastWhenApiKeyIsMissing() {
        assertMissingKeyFailure(new AsyncGeminiClient(null, "gemini-1.5-flash", 1000, 0.2), "gemini");
    }

    @Test
    void customClientPostsToTheConfiguredGateway() throws Exception {
        var requests = new ArrayBlockingQueue<GatewayRequest>(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/gateway/v1/chat/completions", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(new GatewayRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
                byte[] response = """
                    {"choices":[{"message":{"content":"OK"}}],"usage":null}
                    """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/gateway/v1";
            URI endpoint = OpenAIEndpoint.fromBaseUrl(baseUrl + "/");
            assertEquals(URI.create(baseUrl + "/chat/completions"), endpoint);
            assertEquals(endpoint, OpenAIEndpoint.fromBaseUrl(baseUrl + "/chat/completions/"));
            assertNull(OpenAIEndpoint.fromBaseUrl("http://user:pass@localhost/v1"));

            AsyncLLMClient client = new AsyncOpenAIClient("custom", endpoint, "test-key", "gateway-model", 500, 0.2);
            LLMResponse response = client.sendAsync("test prompt", Map.of()).get(5, TimeUnit.SECONDS);
            assertEquals("OK", response.getContent());
            assertEquals("custom", response.getProviderId());
            GatewayRequest request = requests.remove();
            assertEquals("POST", request.method());
            assertEquals("/gateway/v1/chat/completions", request.path());
            assertEquals("Bearer test-key", request.authorization());
            assertEquals("gateway-model", JsonParser.parseString(request.body()).getAsJsonObject()
                .get("model").getAsString());
        } finally {
            server.stop(0);
        }
    }

    private static void assertMissingKeyFailure(AsyncLLMClient client, String providerId) {
        assertEquals(providerId, client.getProviderId());
        assertFalse(client.isHealthy());

        CompletionException exception = assertThrows(CompletionException.class,
            () -> client.sendAsync("build a house", Map.of()).join());

        LLMException llmException = assertInstanceOf(LLMException.class, exception.getCause());
        assertEquals(LLMException.ErrorType.AUTH_ERROR, llmException.getErrorType());
        assertEquals(providerId, llmException.getProviderId());
        assertFalse(llmException.isRetryable());
    }

    private record GatewayRequest(String method, String path, String authorization, String body) {}
}
