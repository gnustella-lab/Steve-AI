package com.steve.ai.llm;

import java.net.URI;

public final class OpenAIEndpoint {
    private static final String CHAT_COMPLETIONS_PATH = "/chat/completions";
    public static final URI DEFAULT = URI.create("https://api.openai.com/v1" + CHAT_COMPLETIONS_PATH);

    private OpenAIEndpoint() {
    }

    /** Returns the configured chat endpoint, or null for an empty or invalid Base URL. */
    public static URI fromBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }

        try {
            URI uri = URI.create(baseUrl.strip().replaceFirst("/+$", ""));
            boolean supportedScheme = "https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme());
            if (!supportedScheme || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535) {
                return null;
            }

            return uri.getRawPath().endsWith(CHAT_COMPLETIONS_PATH)
                ? uri : URI.create(uri + CHAT_COMPLETIONS_PATH);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
