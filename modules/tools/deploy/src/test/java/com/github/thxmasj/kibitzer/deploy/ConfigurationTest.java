package com.github.thxmasj.kibitzer.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/// The committed configuration of the stack kibitzer against the keys `Pulumi.yaml` declares, which Pulumi validates
/// before running the program, while the tests under Pulumi's mocks don't
class ConfigurationTest {

  private static final Pattern KEY = Pattern.compile("^ {2}([\\w:-]+):");

  /// Every key declared without a default, which Pulumi requires, is set in the stack kibitzer, which deploy.yml
  /// deploys, so that its `pulumi up` doesn't fail before deploying anything. The secrets are encrypted by the key in
  /// Key Vault that deploy.yml's environment has, so they are set by `bin/configure-azure.sh kibitzer`, see "Deploying
  /// to Azure" in the README.
  @Test
  void kibitzerSetsTheRequiredKeys() throws IOException {
    List<String> required = config("Pulumi.yaml").entrySet().stream()
        .filter(entry -> entry.getValue().stream().noneMatch(line -> line.trim().startsWith("default:")))
        .map(entry -> "kibitzer:" + entry.getKey())
        .toList();
    assertThat(required).contains("kibitzer:engineKey", "kibitzer:credentialsKey").doesNotContain("kibitzer:apiImage", "kibitzer:release");
    assertThat(config("Pulumi.kibitzer.yaml").keySet()).containsAll(required);
  }

  /// The stack kibitzer sums the games up with Claude, whose API needs a key, which the program requires
  @Test
  void kibitzerHasAModel() throws IOException {
    assertThat(Files.readAllLines(Path.of("Pulumi.kibitzer.yaml"))).contains("  kibitzer:llmApi: anthropic");
    assertThat(config("Pulumi.kibitzer.yaml")).containsKey("kibitzer:llmApiKey");
  }

  /// The keys under `config` of the YAML file, each with the lines indented below it. Both files indent each key under
  /// `config` by two spaces, and what belongs to a key by more.
  private static Map<String, List<String>> config(String file) throws IOException {
    List<String> lines = Files.readAllLines(Path.of(file));
    Map<String, List<String>> keys = new LinkedHashMap<>();
    String key = null;
    for (String line : lines.subList(lines.indexOf("config:") + 1, lines.size())) {
      if (!line.isBlank() && !line.startsWith(" "))
        break;
      Matcher match = KEY.matcher(line);
      if (match.find()) {
        key = match.group(1);
        keys.put(key, new ArrayList<>());
      } else if (key != null && line.startsWith("    ")) {
        keys.get(key).add(line);
      }
    }
    return keys;
  }
}
