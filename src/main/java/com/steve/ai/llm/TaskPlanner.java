package com.steve.ai.llm;

import com.steve.ai.SteveMod;
import com.steve.ai.action.Task;
import com.steve.ai.action.TaskValidator;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.llm.async.*;
import com.steve.ai.llm.resilience.LLMFallbackHandler;
import com.steve.ai.llm.resilience.ResilientLLMClient;
import com.steve.ai.memory.WorldKnowledge;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public class TaskPlanner implements AutonomyPlanner {
    // Legacy synchronous clients (for backward compatibility)
    private final OpenAIClient openAIClient;
    private final OpenAIClient customClient;
    private final GeminiClient geminiClient;
    private final GroqClient groqClient;

    // Resilient clients used by the non-blocking planning path.
    private final AsyncLLMClient asyncOpenAIClient;
    private final AsyncLLMClient asyncCustomClient;
    private final AsyncLLMClient asyncGroqClient;
    private final AsyncLLMClient asyncGeminiClient;
    private final LLMCache llmCache;
    private final LLMFallbackHandler fallbackHandler;

    public TaskPlanner() {
        URI customEndpoint = OpenAIEndpoint.fromBaseUrl(SteveConfig.CUSTOM_BASE_URL.get());
        String customApiKey = SteveConfig.getCustomApiKey();

        // Legacy clients
        this.openAIClient = new OpenAIClient();
        this.customClient = new OpenAIClient(customEndpoint, customApiKey, SteveConfig.CUSTOM_MODEL::get);
        this.geminiClient = new GeminiClient();
        this.groqClient = new GroqClient();

        // Initialize async infrastructure (shared across all Steves)
        this.llmCache = SteveMod.getSharedLLMCache();
        this.fallbackHandler = SteveMod.getSharedFallbackHandler();

        // Resolve provider-specific API keys (config → env var fallback)
        String openaiApiKey = SteveConfig.getOpenAIApiKey();
        String openaiModel = SteveConfig.OPENAI_MODEL.get();
        String groqApiKey = SteveConfig.getGroqApiKey();
        String groqModel = SteveConfig.GROQ_MODEL.get();
        String geminiApiKey = SteveConfig.getGeminiApiKey();
        String geminiModel = SteveConfig.GEMINI_MODEL.get();
        int maxTokens = SteveConfig.MAX_TOKENS.get();
        double temperature = SteveConfig.TEMPERATURE.get();

        // Create base async clients with correct provider-specific credentials
        AsyncLLMClient baseOpenAI = new AsyncOpenAIClient(openaiApiKey, openaiModel, maxTokens, temperature);
        AsyncLLMClient baseGroq = new AsyncGroqClient(groqApiKey, groqModel, maxTokens, temperature);
        AsyncLLMClient baseGemini = new AsyncGeminiClient(geminiApiKey, geminiModel, maxTokens, temperature);
        AsyncLLMClient baseCustom = new AsyncOpenAIClient(
            "custom", customEndpoint, customApiKey, SteveConfig.CUSTOM_MODEL.get(), maxTokens, temperature);

        this.asyncOpenAIClient = withResilience(baseOpenAI);
        this.asyncGroqClient = withResilience(baseGroq);
        this.asyncGeminiClient = withResilience(baseGemini);
        this.asyncCustomClient = withResilience(baseCustom);

        SteveMod.LOGGER.info("TaskPlanner initialized with async resilient clients " +
            "(providers: openai={}, groq={}, gemini={}, custom={})",
            baseOpenAI.isHealthy() ? "configured" : "unconfigured",
            baseGroq.isHealthy() ? "configured" : "unconfigured",
            baseGemini.isHealthy() ? "configured" : "unconfigured",
            baseCustom.isHealthy() ? "configured" : "unconfigured");
    }

    private AsyncLLMClient withResilience(AsyncLLMClient client) {
        return new ResilientLLMClient(client, llmCache, fallbackHandler,
            (response, requestParameters) -> ResponseParser.parseAIResponse(
                response.getContent(), requestedHorizon(requestParameters)) != null);
    }

    @Override
    public CompletableFuture<ResponseParser.ParsedResponse> plan(PlanningContext context) {
        if (context == null || context.getPrimaryGoal() == null) {
            return CompletableFuture.completedFuture(null);
        }
        try {
            String systemPrompt = PromptBuilder.buildSystemPrompt(context.getMaxPlanHorizon());
            String userPrompt = PromptBuilder.buildPlanningPrompt(context);
            String provider = SteveConfig.AI_PROVIDER.get().toLowerCase(Locale.ROOT);
            String modelForProvider = getModel(provider);
            Map<String, Object> params = Map.of(
                "systemPrompt", systemPrompt,
                "fallbackPrompt", context.getPrimaryGoal().getDescription(),
                "model", modelForProvider,
                "maxTokens", SteveConfig.MAX_TOKENS.get(),
                "temperature", SteveConfig.TEMPERATURE.get(),
                "goalId", context.getPrimaryGoal().getId().toString(),
                "horizon", context.getMaxPlanHorizon(),
                "observation", context.getObservation() == null ? "none" : context.getObservation().toPromptContext()
            );
            return getAsyncClient(provider).sendAsync(userPrompt, params)
                .thenApply(response -> {
                    if (response == null || response.getContent() == null) return null;
                    return ResponseParser.parseAIResponse(response.getContent(), context.getMaxPlanHorizon());
                })
                .exceptionally(throwable -> {
                    SteveMod.LOGGER.warn("Autonomous planning failed for goal {}: {}",
                        context.getPrimaryGoal().getId(), throwable.getClass().getSimpleName());
                    return null;
                });
        } catch (RuntimeException exception) {
            SteveMod.LOGGER.warn("Autonomous planning setup failed: {}", exception.getClass().getSimpleName());
            return CompletableFuture.completedFuture(null);
        }
    }

    public ResponseParser.ParsedResponse planTasks(SteveEntity steve, String command) {
        try {
            String systemPrompt = PromptBuilder.buildSystemPrompt();
            WorldKnowledge worldKnowledge = new WorldKnowledge(steve);
            String userPrompt = PromptBuilder.buildUserPrompt(steve, command, worldKnowledge);
            
            String provider = SteveConfig.AI_PROVIDER.get().toLowerCase(Locale.ROOT);
            SteveMod.LOGGER.info(
                "Requesting AI plan for Steve '{}' using {}: {}", steve.getSteveName(), provider, command);
            
            String response = getAIResponse(provider, systemPrompt, userPrompt);
            
            if (response == null) {
                SteveMod.LOGGER.error("Failed to get AI response for command: {}", command);
                return null;
            }
            ResponseParser.ParsedResponse parsedResponse = ResponseParser.parseAIResponse(response);
            
            if (parsedResponse == null) {
                SteveMod.LOGGER.error("Failed to parse AI response");
                return null;
            }
            
            SteveMod.LOGGER.info("Plan: {} ({} tasks)", parsedResponse.getPlan(), parsedResponse.getTasks().size());
            
            return parsedResponse;
            
        } catch (Exception e) {
            SteveMod.LOGGER.error("Error planning tasks", e);
            return null;
        }
    }

    private String getAIResponse(String provider, String systemPrompt, String userPrompt) {
        String response = switch (provider) {
            case "groq" -> groqClient.sendRequest(systemPrompt, userPrompt);
            case "gemini" -> geminiClient.sendRequest(systemPrompt, userPrompt);
            case "openai" -> openAIClient.sendRequest(systemPrompt, userPrompt);
            case "custom" -> customClient.sendRequest(systemPrompt, userPrompt);
            default -> {
                SteveMod.LOGGER.warn("Unknown AI provider '{}', using Groq", provider);
                yield groqClient.sendRequest(systemPrompt, userPrompt);
            }
        };

        if (response == null && !provider.equals("groq") && !provider.equals("custom")) {
            SteveMod.LOGGER.warn("{} failed, trying Groq as fallback", provider);
            response = groqClient.sendRequest(systemPrompt, userPrompt);
        }

        return response;
    }

    /**
     * Asynchronously plans tasks for Steve using the configured LLM provider.
     *
     * <p>This method returns immediately with a CompletableFuture, allowing the game thread
     * to continue without blocking. The actual LLM call is executed on a separate thread pool
     * with full resilience patterns (circuit breaker, retry, rate limiting, caching).</p>
     *
     * <p><b>Non-blocking:</b> Game thread is never blocked</p>
     * <p><b>Resilient:</b> Automatic retry, circuit breaker, fallback on failure</p>
     * <p><b>Cached:</b> Repeated prompts may hit cache (40-60% hit rate)</p>
     *
     * @param steve   The Steve entity making the request
     * @param command The user command to plan
     * @return CompletableFuture that completes with the parsed response, or null on failure
     */
    public CompletableFuture<ResponseParser.ParsedResponse> planTasksAsync(SteveEntity steve, String command) {
        try {
            String systemPrompt = PromptBuilder.buildSystemPrompt();
            WorldKnowledge worldKnowledge = new WorldKnowledge(steve);
            String userPrompt = PromptBuilder.buildUserPrompt(steve, command, worldKnowledge);

            String provider = SteveConfig.AI_PROVIDER.get().toLowerCase(Locale.ROOT);
            SteveMod.LOGGER.info("[Async] Requesting AI plan for Steve '{}' using {}: {}",
                steve.getSteveName(), provider, command);

            // Build params map with provider-specific model
            String modelForProvider = getModel(provider);

            Map<String, Object> params = Map.of(
                "systemPrompt", systemPrompt,
                "fallbackPrompt", command,
                "model", modelForProvider,
                "maxTokens", SteveConfig.MAX_TOKENS.get(),
                "temperature", SteveConfig.TEMPERATURE.get()
            );

            // Select async client based on provider
            AsyncLLMClient client = getAsyncClient(provider);

            // Execute async request
            return client.sendAsync(userPrompt, params)
                .thenApply(response -> {
                    String content = response.getContent();
                    if (content == null || content.isEmpty()) {
                        SteveMod.LOGGER.error("[Async] Empty response from LLM");
                        return null;
                    }

                    ResponseParser.ParsedResponse parsed = ResponseParser.parseAIResponse(content);
                    if (parsed == null) {
                        SteveMod.LOGGER.error("[Async] Failed to parse AI response");
                        return null;
                    }

                    SteveMod.LOGGER.info("[Async] Plan received: {} ({} tasks, {}ms, {} tokens, cache: {})",
                        parsed.getPlan(),
                        parsed.getTasks().size(),
                        response.getLatencyMs(),
                        response.getTokensUsed(),
                        response.isFromCache());

                    return parsed;
                })
                .exceptionally(throwable -> {
                    SteveMod.LOGGER.error("[Async] Error planning tasks: {}", throwable.getMessage());
                    return null;
                });

        } catch (Exception e) {
            SteveMod.LOGGER.error("[Async] Error setting up task planning", e);
            return CompletableFuture.completedFuture(null);
        }
    }

    private static String getModel(String provider) {
        return switch (provider) {
            case "openai" -> SteveConfig.OPENAI_MODEL.get();
            case "custom" -> SteveConfig.CUSTOM_MODEL.get();
            case "gemini" -> SteveConfig.GEMINI_MODEL.get();
            default -> SteveConfig.GROQ_MODEL.get();
        };
    }

    /**
     * Returns the appropriate async client based on provider config.
     *
     * @param provider Provider name ("openai", "custom", "groq", "gemini")
     * @return Resilient async client
     */
    private AsyncLLMClient getAsyncClient(String provider) {
        return switch (provider) {
            case "openai" -> asyncOpenAIClient;
            case "custom" -> asyncCustomClient;
            case "gemini" -> asyncGeminiClient;
            case "groq" -> asyncGroqClient;
            default -> {
                SteveMod.LOGGER.warn("[Async] Unknown provider '{}', using Groq", provider);
                yield asyncGroqClient;
            }
        };
    }

    /**
     * Returns the LLM cache for monitoring.
     *
     * @return LLM cache instance
     */
    public LLMCache getLLMCache() {
        return llmCache;
    }

    /**
     * Checks if the specified provider's async client is healthy.
     *
     * @param provider Provider name
     * @return true if healthy (circuit breaker not OPEN)
     */
    public boolean isProviderHealthy(String provider) {
        return getAsyncClient(provider).isHealthy();
    }

    private static int requestedHorizon(Map<String, Object> requestParameters) {
        Object horizon = requestParameters == null ? null : requestParameters.get("horizon");
        return horizon instanceof Number number ? Math.max(1, Math.min(64, number.intValue())) : 64;
    }

    public boolean validateTask(Task task) {
        return TaskValidator.isValid(task);
    }

    public List<Task> validateAndFilterTasks(List<Task> tasks) {
        return tasks.stream()
            .filter(this::validateTask)
            .toList();
    }
}

