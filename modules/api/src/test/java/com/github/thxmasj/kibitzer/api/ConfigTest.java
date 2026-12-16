package com.github.thxmasj.kibitzer.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.thxmasj.backend.http.Headers;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;

public class ConfigTest {

  @Test
  public void claudeIsReachedOnlineWithTheKeyByDefault() {
    var model = Config.model(Map.of("LLM_API", "anthropic", "LLM_API_KEY", "secret"));
    assertThat(model.uri()).isEqualTo(URI.create("https://api.anthropic.com"));
    assertThat(model.model()).isEqualTo("claude-opus-5-5");
    assertThat(model.credentials()).isEqualTo(Headers.of("x-api-key", "secret"));
  }

  @Test
  public void aLocalModelNeedsItsUrlAndNameButNoKey() {
    var model = Config.model(Map.of("LLM_API", "openai", "LLM_URL", "http://localhost:11434/v1", "LLM_MODEL", "qwen3:14b"));
    assertThat(model.credentials()).isEqualTo(Headers.of());
    assertThatThrownBy(() -> Config.model(Map.of("LLM_API", "openai", "LLM_MODEL", "qwen3:14b")))
        .hasMessage("Environment variable LLM_URL is required with LLM_API openai");
  }

  @Test
  public void withoutAnApiTheGamesAreNotSummedUp() {
    assertThat(Config.model(Map.of())).isNull();
  }

}
