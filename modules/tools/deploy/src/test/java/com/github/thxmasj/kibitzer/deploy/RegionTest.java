package com.github.thxmasj.kibitzer.deploy;

import static com.github.thxmasj.backend.deploy.FunctionsAppArgs.Alerts.alerts;
import static org.assertj.core.api.Assertions.assertThat;

import com.pulumi.test.Mocks;
import com.pulumi.test.PulumiTest;
import com.pulumi.test.TestOptions;
import com.pulumi.test.internal.PulumiTestInternal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/// The region of the engine service, `engineLocation`, under Pulumi's mocks, with the configuration the deployment
/// diagram is drawn with, or one changed from it, and an image pinned by digest, which is deployed as it is. Only the
/// engine service is created: the API's function app would pull its image, and `Release` would look the images up,
/// which deploy-azure doesn't do only when it draws the diagram.
class RegionTest {

  private static final String ENGINE_IMAGE = "ghcr.io/the-backend-project/kibitzer-engine@sha256:0";

  /// The types of the resources of a container app which are in a region, as deploy-azure gives them one
  private static final List<String> REGIONAL = List.of(
      "azure-native:resources:ResourceGroup",
      "azure-native:managedidentity:UserAssignedIdentity",
      "azure-native:keyvault:Vault",
      "azure-native:operationalinsights:Workspace",
      "azure-native:app:ManagedEnvironment",
      "azure-native:app:ContainerApp",
      "azure-native:monitor:ScheduledQueryRule");

  private final List<Mocks.ResourceArgs> registered = new CopyOnWriteArrayList<>();

  @AfterEach
  void cleanup() {
    PulumiTest.cleanup();
  }

  @Test
  void theEngineServiceIsInTheRegionGiven() {
    Map<String, String> configuration = new HashMap<>(Deploy.DIAGRAM_CONFIGURATION);
    configuration.put("kibitzer:engineLocation", "uksouth");
    deploy(configuration);

    assertThat(registered).extracting(r -> r.type).containsAll(REGIONAL);
    assertThat(registered).filteredOn(r -> REGIONAL.contains(r.type))
        .allSatisfy(r -> assertThat(r.inputs).as(r.type + " " + r.name).containsEntry("location", "uksouth"));
  }

  @Test
  void theEngineServiceIsInTheRegionOfTheStackByDefault() {
    deploy(Deploy.DIAGRAM_CONFIGURATION);

    assertThat(registered).extracting(r -> r.type).containsAll(REGIONAL);
    assertThat(registered).filteredOn(r -> REGIONAL.contains(r.type))
        .allSatisfy(r -> assertThat(r.inputs).as(r.type + " " + r.name).doesNotContainKey("location"));
  }

  private void deploy(Map<String, String> configuration) {
    PulumiTestInternal.builder()
        .options(TestOptions.builder().projectName("kibitzer").stackName("test").preview(false).build())
        .mocks(new RecordingMocks(registered))
        .config(configuration)
        .build()
        .runTest(ctx -> Deploy.engine(Settings.of(ctx.config()), ENGINE_IMAGE, alerts()))
        .throwOnError();
  }

  /// Mocks recording the resources registered, with their inputs, and giving them the outputs `ContainerApp` reads
  private record RecordingMocks(List<ResourceArgs> registered) implements Mocks {

    @Override
    public CompletableFuture<ResourceResult> newResourceAsync(ResourceArgs args) {
      registered.add(args);
      Map<String, Object> outputs = new HashMap<>(args.inputs);
      // An identity is given in a shape other than the one it is read in
      outputs.remove("identity");
      outputs.putIfAbsent("name", args.name);
      String name = String.valueOf(outputs.get("name"));
      switch (args.type) {
        case "azure-native:managedidentity:UserAssignedIdentity" -> {
          outputs.put("clientId", name);
          outputs.put("principalId", name);
          outputs.put("tenantId", "0");
        }
        case "azure-native:keyvault:Vault" -> outputs.put("properties", Map.of(
            "tenantId", "0", "sku", Map.of("family", "A", "name", "standard"),
            "vaultUri", "https://" + name + ".vault.azure.net/"));
        case "azure-native:keyvault:Secret" -> outputs.put("properties", Map.of(
            "secretUriWithVersion", "https://" + args.inputs.get("vaultName") + ".vault.azure.net/secrets/" + name
                + "/0"));
        case "azure-native:operationalinsights:Workspace" -> outputs.put("customerId", name);
        case "azure-native:app:ManagedEnvironment" -> outputs.put("defaultDomain", name + ".azurecontainerapps.io");
        case "azure-native:app:ContainerApp" -> {
          // The host name of the container app is its name in the default domain of its environment
          String environment = String.valueOf(args.inputs.get("managedEnvironmentId"));
          @SuppressWarnings("unchecked")
          Map<String, Object> configuration = new HashMap<>((Map<String, Object>) args.inputs.get("configuration"));
          configuration.put("ingress", Map.of("fqdn", name + "."
              + environment.substring(environment.lastIndexOf('/') + 1) + ".azurecontainerapps.io"));
          outputs.put("configuration", configuration);
        }
        default -> {}
      }
      String id = "/subscriptions/0/resourceGroups/" + args.inputs.get("resourceGroupName") + "/providers/"
          + args.type + "/" + name;
      return CompletableFuture.completedFuture(ResourceResult.of(Optional.of(id), outputs));
    }

    /// The results of the functions the components call
    @Override
    public CompletableFuture<Map<String, Object>> callAsync(CallArgs args) {
      return CompletableFuture.completedFuture(Map.of(
          "tenantId", "0",
          "subscriptionId", "0",
          "objectId", "0",
          "clientId", "0",
          "primarySharedKey", "0"));
    }
  }
}
