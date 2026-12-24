package com.github.thxmasj.kibitzer.deploy;

import static com.github.thxmasj.backend.deploy.SqlDatabaseArgs.sqlDatabaseArgs;

import com.github.thxmasj.backend.deploy.SqlDatabaseArgs;
import com.pulumi.Config;
import com.pulumi.core.Output;
import com.pulumi.core.TypeShape;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/// The settings of the stack configuration, described in `Pulumi.yaml`
///
/// @param apiImage the image of the API, in a registry, pinned by its digest
/// @param engineImage the image of the engine service, in a registry which Container Apps pulls it from without a
///     login, pinned by its digest
/// @param engineKey the key of the engine service, which the API sends with every game
/// @param credentialsKey the key the API keys of the users are sealed with
/// @param llmApi the API of the language model configured, or empty for none
/// @param llmModel the model, or empty for the API's default
/// @param llmApiKey the API key of the model, or empty for none
/// @param engineCpu the vCPUs of each replica of the engine service
/// @param engineMaximumReplicaCount the most replicas of the engine service
/// @param apiMaximumInstanceCount the most instances of the API
/// @param apiEnvironment more environment variables of the API, which override the program's
/// @param engineEnvironment more environment variables of the engine service, which override the program's
/// @param engineLocation the region of the engine service, or empty for the stack's, `azure-native:location`
/// @param database the settings of the database of the API
/// @param deployerIp the address of the deploying machine, or empty to look it up
/// @param alertEmails who is notified of the alerts on events
record Settings(
    String apiImage,
    String engineImage,
    Output<String> engineKey,
    Output<String> credentialsKey,
    String llmApi,
    String llmModel,
    Output<String> llmApiKey,
    double engineCpu,
    int engineMaximumReplicaCount,
    int apiMaximumInstanceCount,
    Map<String, String> apiEnvironment,
    Map<String, String> engineEnvironment,
    Optional<String> engineLocation,
    SqlDatabaseArgs database,
    Optional<String> deployerIp,
    List<String> alertEmails
) {

  /// The settings of the stack, with the defaults of `Pulumi.yaml` for those it doesn't have
  static Settings of(Config config) {
    String llmApi = optional(config, "llmApi").orElse("");
    if (!List.of("", "anthropic", "openai").contains(llmApi))
      throw new IllegalArgumentException("The stack setting llmApi is anthropic, openai or empty, not " + llmApi);
    // Anthropic's API needs a key, a model run elsewhere may not
    Output<String> llmApiKey = llmApi.equals("anthropic")
        ? config.requireSecret("llmApiKey")
        : config.getSecret("llmApiKey").applyValue(key -> key.orElse(""));
    double engineCpu = config.getDouble("engineCpu").orElse(2.0);
    if (engineCpu < 1)
      throw new IllegalArgumentException("The stack setting engineCpu is at least 1, as each game has an engine of"
          + " one thread, not " + engineCpu);
    return new Settings(
        required(config, "apiImage"),
        required(config, "engineImage"),
        config.requireSecret("engineKey"),
        config.requireSecret("credentialsKey"),
        llmApi,
        optional(config, "llmModel").orElse(""),
        llmApiKey,
        engineCpu,
        config.getInteger("engineMaximumReplicaCount").orElse(2),
        config.getInteger("apiMaximumInstanceCount").orElse(10),
        config.getObject("apiEnvironment", TypeShape.map(String.class, String.class)).orElse(Map.of()),
        config.getObject("engineEnvironment", TypeShape.map(String.class, String.class)).orElse(Map.of()),
        optional(config, "engineLocation"),
        sqlDatabaseArgs().useFreeLimit(config.getBoolean("databaseUseFreeLimit").orElse(true)).build(),
        optional(config, "deployerIp"),
        config.getObject("alertEmails", TypeShape.list(String.class)).orElse(List.of())
    );
  }

  /// An image, which `Pulumi.yaml` declares with the default `""` so that the committed configuration needn't have
  /// it, as `deploy.yml` sets it for each release
  private static String required(Config config, String key) {
    return optional(config, key).orElseThrow(() -> new IllegalArgumentException("The stack setting " + key
        + " is required: the image of a release, pinned by its digest, as deploy.yml sets it"));
  }

  /// A setting which `Pulumi.yaml` declares with the default `""`, as a setting without a default is required
  private static Optional<String> optional(Config config, String key) {
    return config.get(key).filter(value -> !value.isBlank());
  }
}
