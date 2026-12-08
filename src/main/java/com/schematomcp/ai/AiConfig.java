package com.schematomcp.ai;

import java.util.Map;
import java.util.Optional;

/**
 * Connection settings for an OpenAI-compatible chat completion endpoint.
 *
 * <p>Configuration is read from the environment variables {@code AI_BASE_URL},
 * {@code AI_API_KEY} and {@code AI_MODEL}. The API key is never exposed by {@link #toString()}.</p>
 *
 * @param baseUrl base URL of the endpoint, without trailing slashes
 * @param apiKey  API key sent as a bearer token
 * @param model   model name sent in every request
 */
public record AiConfig(String baseUrl, String apiKey, String model) {

    private static final String BASE_URL = "AI_BASE_URL";
    private static final String API_KEY = "AI_API_KEY";
    private static final String MODEL = "AI_MODEL";

    /**
     * Reads the configuration from the process environment.
     *
     * @return the configuration when all three variables are set, otherwise empty
     */
    public static Optional<AiConfig> fromEnv() {
        return from(System.getenv());
    }

    /**
     * Reads the configuration from a map of environment variables.
     *
     * <p>The keys {@code AI_BASE_URL}, {@code AI_API_KEY} and {@code AI_MODEL} are required. The
     * result is empty unless all three are present and non-blank. Trailing slashes are removed from
     * the base URL.</p>
     *
     * @param env environment variables, may be {@code null}
     * @return the configuration when complete, otherwise empty
     */
    public static Optional<AiConfig> from(Map<String, String> env) {
        if (env == null) {
            return Optional.empty();
        }
        String baseUrl = env.get(BASE_URL);
        String apiKey = env.get(API_KEY);
        String model = env.get(MODEL);
        if (isBlank(baseUrl) || isBlank(apiKey) || isBlank(model)) {
            return Optional.empty();
        }
        return Optional.of(new AiConfig(stripTrailingSlashes(baseUrl), apiKey, model));
    }

    /**
     * Returns a redacted representation that never contains the API key.
     *
     * @return a description with the API key replaced by {@code ***}
     */
    @Override
    public String toString() {
        return "AiConfig[baseUrl=" + baseUrl + ", apiKey=***, model=" + model + "]";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String stripTrailingSlashes(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }
}
