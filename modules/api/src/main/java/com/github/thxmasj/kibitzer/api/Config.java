package com.github.thxmasj.kibitzer.api;

import com.github.thxmasj.backend.core.database.DatabaseClient;
import com.github.thxmasj.kibitzer.LanguageModel;
import com.github.thxmasj.kibitzer.Provider;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/// The configuration of the API, read from environment variables
///
/// @param engine         the base URI of the engine service, or null for `migrate`, which needs none
/// @param engineKey      the key of the engine service, sent with every game, or null if it has none
/// @param model          the language model configured, summing up the games whose submissions choose none, or null if
///                       those are not summed up
/// @param providers      the providers a user may choose a model of with a key of their own, with their base URIs
/// @param language       the language of the summaries of the games whose submissions choose none
/// @param maxTokens      the most tokens of a summary
/// @param credentialsKey the key the credentials of the users' models are sealed with, or null for a random one
/// @param chessCom       the base URI of the published data of chess.com, which the games to pick are read from
/// @param lichess        the base URI of Lichess, which the games to pick are read from too
/// @param explorer       the base URI of the opening explorer of Lichess, which the games are searched by their moves in
/// @param lichessToken   the token of a Lichess account the opening explorer is asked with, or null if the games can't
///                       be searched
record Config(
    int port,
    DatabaseClient.Config database,
    String schema,
    String role,
    URI engine,
    String engineKey,
    Duration analysisTimeout,
    LanguageModel model,
    Map<Provider, URI> providers,
    String language,
    int maxTokens,
    Duration summaryTimeout,
    String credentialsKey,
    URI chessCom,
    URI lichess,
    URI explorer,
    String lichessToken
) {

  static Config fromEnvironment(Map<String, String> env) {
    String engine = env.get("ENGINE_URL");
    return new Config(
        Integer.parseInt(env.getOrDefault("PORT", "8080")),
        DatabaseClient.Config.fromEnvironment(env, "mssql"),
        env.getOrDefault("DATABASE_SCHEMA", "kibitzer"),
        env.get("DATABASE_ROLE"),
        engine != null ? URI.create(engine) : null,
        blankToNull(env.get("ENGINE_KEY")),
        Duration.ofSeconds(Long.parseLong(env.getOrDefault("ANALYSIS_TIMEOUT_SECONDS", "600"))),
        model(env),
        providers(env),
        language(env),
        maxTokens(env),
        Duration.ofSeconds(Long.parseLong(env.getOrDefault("SUMMARY_TIMEOUT_SECONDS", "300"))),
        blankToNull(env.get("CREDENTIALS_KEY")),
        URI.create(env.getOrDefault("CHESS_COM_URL", "https://api.chess.com/pub")),
        URI.create(env.getOrDefault("LICHESS_URL", "https://lichess.org")),
        URI.create(env.getOrDefault("LICHESS_EXPLORER_URL", "https://explorer.lichess.org")),
        blankToNull(env.get("LICHESS_TOKEN"))
    );
  }

  /// The configuration of `migrate`, which needs only the database, and isn't given the secrets of the application,
  /// such as `LLM_API_KEY` and `LICHESS_TOKEN`, where it is deployed with deploy-azure
  static Config forMigration(Map<String, String> env) {
    return new Config(
        0,
        DatabaseClient.Config.fromEnvironment(env, "mssql"),
        env.getOrDefault("DATABASE_SCHEMA", "kibitzer"),
        env.get("DATABASE_ROLE"),
        null,
        null,
        null,
        null,
        Map.of(),
        null,
        0,
        null,
        null,
        null,
        null,
        null,
        null
    );
  }

  /// The providers of `USER_LLM_PROVIDERS`, separated by commas, all of them by default, or none if it is `none`
  static Map<Provider, URI> providers(Map<String, String> env) {
    String ids = env.get("USER_LLM_PROVIDERS");
    var providers = new LinkedHashMap<Provider, URI>();
    if (ids == null || ids.isBlank()) {
      for (Provider provider : Provider.values())
        providers.put(provider, provider.uri());
      return providers;
    }
    if (ids.strip().equals("none"))
      return providers;
    for (String id : ids.split(",")) {
      Provider provider = Provider.of(id.strip());
      if (provider == null)
        throw new IllegalArgumentException("Environment variable USER_LLM_PROVIDERS has an unknown provider: " + id.strip());
      providers.put(provider, provider.uri());
    }
    return providers;
  }

  private static String language(Map<String, String> env) {
    return env.getOrDefault("SUMMARY_LANGUAGE", "Norwegian");
  }

  private static int maxTokens(Map<String, String> env) {
    return Integer.parseInt(env.getOrDefault("LLM_MAX_TOKENS", "16000"));
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s;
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
        language(env),
        maxTokens(env)
    );
  }

}
