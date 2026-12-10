package com.github.thxmasj.kibitzer.api;

import com.github.thxmasj.backend.core.database.DatabaseClient;
import com.github.thxmasj.kibitzer.LanguageModel;
import java.net.URI;
import java.time.Duration;
import java.util.Map;

/// The configuration of the API, read from environment variables
///
/// @param engine the base URI of the engine service, or null for `migrate`, which needs none
/// @param model  the language model summing up the games, or null if they are not summed up
record Config(
    int port,
    DatabaseClient.Config database,
    String schema,
    String role,
    URI engine,
    Duration analysisTimeout,
    LanguageModel model,
    Duration summaryTimeout
) {

  static Config fromEnvironment(Map<String, String> env) {
    String engine = env.get("ENGINE_URL");
    return new Config(
        Integer.parseInt(env.getOrDefault("PORT", "8080")),
        DatabaseClient.Config.fromEnvironment(env, "mssql"),
        env.getOrDefault("DATABASE_SCHEMA", "kibitzer"),
        env.get("DATABASE_ROLE"),
        engine != null ? URI.create(engine) : null,
        Duration.ofSeconds(Long.parseLong(env.getOrDefault("ANALYSIS_TIMEOUT_SECONDS", "600"))),
        model(env),
        Duration.ofSeconds(Long.parseLong(env.getOrDefault("SUMMARY_TIMEOUT_SECONDS", "300")))
    );
  }

  /// The language model of the environment, or null if games are not summed up
  static LanguageModel model(Map<String, String> env) {
    String api = env.get("LLM_API");
    if (api == null || api.isBlank())
      return null;
    boolean anthropic = api.equals(LanguageModel.Anthropic);
    String uri = env.getOrDefault("LLM_URL", anthropic ? "https://api.anthropic.com" : null);
    String model = env.getOrDefault("LLM_MODEL", anthropic ? "claude-opus-5-5" : null);
    String key = env.get("LLM_API_KEY");
    if (uri == null)
      throw new IllegalArgumentException("Environment variable LLM_URL is required with LLM_API " + api);
    if (model == null)
      throw new IllegalArgumentException("Environment variable LLM_MODEL is required with LLM_API " + api);
    if (anthropic && (key == null || key.isBlank()))
      throw new IllegalArgumentException("Environment variable LLM_API_KEY is required with LLM_API " + api);
    return new LanguageModel(
        api,
        URI.create(uri),
        model,
        key == null || key.isBlank() ? null : key,
        env.getOrDefault("SUMMARY_LANGUAGE", "English"),
        Integer.parseInt(env.getOrDefault("LLM_MAX_TOKENS", "16000"))
    );
  }

}
