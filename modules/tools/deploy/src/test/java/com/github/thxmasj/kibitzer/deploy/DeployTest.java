package com.github.thxmasj.kibitzer.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/// The program, run under Pulumi's mocks by the deployment diagram, with the configuration it is drawn with, or one
/// changed from it
class DeployTest {

  /// The paths of the nodes outside Azure reach nodes of the diagram, rather than nodes PlantUML makes of aliases it
  /// doesn't know, as when an app is renamed
  @Test
  void outsideNodesReachTheDiagram() {
    String plantUml = plantUml(Deploy.DIAGRAM_CONFIGURATION);
    Set<String> declared = Pattern.compile("\\bas (\\w+)").matcher(plantUml).results()
        .map(match -> match.group(1)).collect(Collectors.toSet());
    Set<String> reached = Pattern.compile("^(\\w+) -+> (\\w+)", Pattern.MULTILINE).matcher(plantUml).results()
        .filter(match -> Set.of("browser", "deployer").contains(match.group(1)))
        .map(match -> match.group(2)).collect(Collectors.toSet());
    assertThat(reached).containsExactlyInAnyOrder("kibitzer_api", "kibitzer_api_provision", "kibitzer_api_migrate");
    assertThat(declared).containsAll(reached).contains("llm");
  }

  /// The API is given the engine service's URL, and the database only the API and its admin processes reach
  @Test
  void paths() {
    String plantUml = plantUml(Deploy.DIAGRAM_CONFIGURATION);
    assertThat(plantUml).contains("kibitzer_api --> kibitzer_engine : HTTPS");
    assertThat(Pattern.compile("^(\\w+) -+> kibitzer_db : TDS", Pattern.MULTILINE).matcher(plantUml).results()
        .map(match -> match.group(1)))
        .containsExactlyInAnyOrder("kibitzer_api", "kibitzer_api_provision", "kibitzer_api_migrate");
    assertThat(plantUml).contains("<<container app>> as kibitzer_engine").contains("<<function app>> as kibitzer_api");
  }

  /// A model whose API needs no key, as one run elsewhere with the Chat Completions API, or none, needs no
  /// `llmApiKey`, while Anthropic's does
  @Test
  void llmApiKey() {
    Map<String, String> withoutKey = new HashMap<>(Deploy.DIAGRAM_CONFIGURATION);
    withoutKey.remove("kibitzer:llmApiKey");
    assertThat(plantUml(with(withoutKey, "kibitzer:llmApi", "openai"))).contains("kibitzer_api");
    assertThat(plantUml(with(withoutKey, "kibitzer:llmApi", ""))).contains("kibitzer_api");
    assertThatThrownBy(() -> plantUml(withoutKey)).hasStackTraceContaining("llmApiKey");
  }

  /// The images are the release's, which deploy.yml sets, so a stack without one fails rather than deploying another
  @Test
  void imagesAreRequired() {
    assertThatThrownBy(() -> plantUml(with(Deploy.DIAGRAM_CONFIGURATION, "kibitzer:engineImage", "")))
        .hasStackTraceContaining("engineImage is required");
  }

  /// Each replica of the engine service has at least the vCPU of the engine of one game
  @Test
  void engineCpu() {
    assertThatThrownBy(() -> plantUml(with(Deploy.DIAGRAM_CONFIGURATION, "kibitzer:engineCpu", "0.5")))
        .hasStackTraceContaining("engineCpu is at least 1");
  }

  private static Map<String, String> with(Map<String, String> configuration, String key, String value) {
    Map<String, String> changed = new HashMap<>(configuration);
    changed.put(key, value);
    return changed;
  }

  private static String plantUml(Map<String, String> configuration) {
    return Deploy.diagram().configuration("kibitzer", "test", configuration).plantUml();
  }
}
