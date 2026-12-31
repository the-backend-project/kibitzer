package com.github.thxmasj.kibitzer.deploy;

import static com.github.thxmasj.backend.deploy.ContainerAppArgs.containerAppArgs;
import static com.github.thxmasj.backend.deploy.FunctionsAppArgs.Alerts.alerts;
import static com.github.thxmasj.backend.deploy.FunctionsAppArgs.Database.database;
import static com.github.thxmasj.backend.deploy.FunctionsAppArgs.Environment.environment;
import static com.github.thxmasj.backend.deploy.FunctionsAppArgs.Scale.scale;
import static com.github.thxmasj.backend.deploy.FunctionsAppArgs.functionsAppArgs;

import com.github.thxmasj.backend.deploy.ContainerApp;
import com.github.thxmasj.backend.deploy.ContainerAppArgs;
import com.github.thxmasj.backend.deploy.DeploymentDiagram;
import com.github.thxmasj.backend.deploy.FunctionsAppArgs.Alerts;
import com.github.thxmasj.backend.deploy.FunctionsApp;
import com.github.thxmasj.backend.deploy.Release;
import com.github.thxmasj.backend.deploy.SqlDatabase;
import com.pulumi.Context;
import com.pulumi.Pulumi;
import com.pulumi.core.Output;
import com.pulumi.resources.ComponentResourceOptions;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/// The Pulumi program deploying kibitzer to Azure, configured by the stack configuration described in `Pulumi.yaml`,
/// which `bin/configure-azure.sh` sets up, with the components of deploy-azure:
///
/// - the images of a release, found by `Release` in the registry the release published them to: the release of the
///   setting `release`, or the latest one, unless the settings `apiImage` and `engineImage` give them,
/// - the engine service as a `ContainerApp`, which runs its image as it is, so that Stockfish gets the image's loader
///   and C library, with as many vCPUs as games it analyses at once, in the stack's region or one of its own,
/// - the API as a `FunctionsApp`, with an `SqlDatabase` of its own, which its migrate admin process migrates, given the
///   engine service's URL as an output, so that one stack deploys both.
///
/// The ingress of Container Apps, and the front end of a function app, end a request after about 240 seconds, and an
/// analysis is one request to the engine service: so the engine service stops an analysis after
/// [#ENGINE_TIMEOUT_SECONDS], and the API sends it again after [#ANALYSIS_TIMEOUT_SECONDS].
///
/// Usage:
///
/// - Run by Pulumi, with no arguments, from `Pulumi.yaml`.
/// - `java -jar target/kibitzer-deploy.jar diagram <file>` draws the deployment diagram as SVG into the file, under
///   Pulumi's mocks, with [#DIAGRAM_CONFIGURATION] rather than a stack's, so that it needs neither Pulumi nor the
///   stack's secrets. Used by `bin/draw-diagrams.sh`.
public final class Deploy {

  /// The longest an analysis may take on the engine service, below the 240 seconds of the ingress of Container Apps
  static final int ENGINE_TIMEOUT_SECONDS = 220;
  /// The longest the API waits for an analysis before sending it again, after the engine service has given up
  static final int ANALYSIS_TIMEOUT_SECONDS = 240;

  /// The configuration the deployment diagram is drawn with: that of a stack, but for the keys, which the diagram
  /// doesn't show. It has no images: `Release` looks nothing up when the diagram is drawn.
  static final Map<String, String> DIAGRAM_CONFIGURATION = Map.of(
      "kibitzer:engineKey", "engine-key",
      "kibitzer:credentialsKey", "credentials-key",
      "kibitzer:llmApi", "anthropic",
      "kibitzer:llmApiKey", "llm-api-key",
      "kibitzer:deployerIp", "192.0.2.1",
      "azure-native:location", "swedencentral"
  );

  private Deploy() {}

  public static void main(String[] args) {
    if (args.length == 0) {
      Pulumi.run(Deploy::stack);
    } else if (args[0].equals("diagram") && args.length == 2) {
      diagram().configuration("kibitzer", "diagram", DIAGRAM_CONFIGURATION).draw(Path.of(args[1]));
    } else {
      System.err.println("Usage: kibitzer-deploy [diagram <file>]");
      System.exit(2);
    }
  }

  /// The deployment diagram of the program, with the nodes outside Azure
  static DeploymentDiagram diagram() {
    return DeploymentDiagram.of(Deploy::stack).outside(OUTSIDE);
  }

  static void stack(Context ctx) {
    Settings settings = Settings.of(ctx.config());
    var images = Release.of(ctx)
        .image("apiImage", "kibitzer-api")
        .image("engineImage", "kibitzer-engine")
        .resolve();
    var alerts = alerts().emails(settings.alertEmails());
    var engine = engine(settings, images.get("engineImage"), alerts);

    Map<String, String> apiVariables = new LinkedHashMap<>();
    apiVariables.put("ANALYSIS_TIMEOUT_SECONDS", String.valueOf(ANALYSIS_TIMEOUT_SECONDS));
    if (!settings.llmApi().isEmpty())
      apiVariables.put("LLM_API", settings.llmApi());
    if (!settings.llmModel().isEmpty())
      apiVariables.put("LLM_MODEL", settings.llmModel());

    var sqlDatabase = new SqlDatabase("kibitzer-db", settings.database(), ComponentResourceOptions.Empty);
    var database = database("kibitzer", "Kibitzer", sqlDatabase.databaseId());
    settings.deployerIp().ifPresent(database::deployerIp);

    var api = new FunctionsApp("kibitzer-api", functionsAppArgs(images.get("apiImage"))
        .database(database)
        .environment(environment()
            .variables(merge(apiVariables, settings.apiEnvironment()))
            // The URL ends with a slash
            .outputs(Map.of("ENGINE_URL", engine.url().applyValue(url -> url.replaceAll("/+$", ""))))
            .secrets(Output.tuple(settings.engineKey(), settings.credentialsKey(), settings.llmApiKey(), settings.lichessToken())
                .applyValue(keys -> {
                  Map<String, String> secrets = new LinkedHashMap<>();
                  secrets.put("ENGINE_KEY", keys.t1);
                  secrets.put("CREDENTIALS_KEY", keys.t2);
                  if (!keys.t3.isEmpty())
                    secrets.put("LLM_API_KEY", keys.t3);
                  if (!keys.t4.isEmpty())
                    secrets.put("LICHESS_TOKEN", keys.t4);
                  return secrets;
                })))
        .scale(scale().maximumInstanceCount(settings.apiMaximumInstanceCount()))
        .alerts(alerts)
        .build(), ComponentResourceOptions.Empty);

    ctx.export("url", api.url());
    ctx.export("engineUrl", engine.url());
    ctx.export("functionAppName", api.functionAppName());
    ctx.export("containerAppName", engine.containerAppName());
    ctx.export("databaseId", sqlDatabase.databaseId());
  }

  /// The engine service, of the image, in the stack's region or the one of `engineLocation`
  static ContainerApp engine(Settings settings, String image, Alerts.Builder alerts) {
    var args = containerAppArgs(image)
        .environment(environment()
            .variables(merge(Map.of(
                // One game for each vCPU, each analysed by an engine of one thread
                "ENGINE_CONCURRENCY", String.valueOf((int) settings.engineCpu()),
                "ENGINE_TIMEOUT_SECONDS", String.valueOf(ENGINE_TIMEOUT_SECONDS)
            ), settings.engineEnvironment()))
            .secrets(settings.engineKey().applyValue(key -> Map.of("ENGINE_KEY", key))))
        .scale(ContainerAppArgs.Scale.scale()
            .cpu(settings.engineCpu())
            .maximumReplicaCount(settings.engineMaximumReplicaCount()))
        .alerts(alerts);
    // A region of its own, when the stack's has no capacity for Container Apps
    settings.engineLocation().ifPresent(args::location);
    return new ContainerApp("kibitzer-engine", args.build(), ComponentResourceOptions.Empty);
  }

  /// The variables of the program, with those of the stack on top
  private static Map<String, String> merge(Map<String, String> program, Map<String, String> stack) {
    Map<String, String> merged = new LinkedHashMap<>(program);
    merged.putAll(stack);
    return merged;
  }

  /// The nodes of the deployment diagram outside Azure: the browsers and clients posting games to the API, above it,
  /// the provider of the language model it sends the games to be summed up, and the deploying machine, which calls the
  /// function apps provisioning the database and running the migrate admin process
  private static final String OUTSIDE = """
      node "Browser or client" <<device>> as browser
      node "Provider of a language model" <<system>> as llm
      node "**Deploying machine**\\n----\\n<<artifact>> kibitzer-deploy, run by Pulumi" <<device>> as deployer
      browser -[hidden]right- llm
      llm -[hidden]right- deployer
      browser --> kibitzer_api : HTTPS
      kibitzer_api --> llm : HTTPS
      deployer --> kibitzer_api_provision : HTTPS
      deployer --> kibitzer_api_migrate : HTTPS
      """;
}
