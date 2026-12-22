package com.github.thxmasj.kibitzer.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.kibitzer.Provider;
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
  public void migrationNeedsNoKeyOfTheModel() {
    var env = Map.of("LLM_API", "anthropic", "DATABASE_HOST", "localhost", "DATABASE_NAME", "kibitzer", "DATABASE_USER", "kibitzer", "DATABASE_PASSWORD", "secret", "DATABASE_SCHEMA", "chess", "DATABASE_ROLE", "Chess");
    assertThatThrownBy(() -> Config.fromEnvironment(env))
        .hasMessage("Environment variable LLM_API_KEY is required with LLM_API anthropic");
    Config config = Config.forMigration(env);
    assertThat(config.schema()).isEqualTo("chess");
    assertThat(config.role()).isEqualTo("Chess");
  }

  @Test
  public void withoutAnApiTheGamesAreNotSummedUp() {
    assertThat(Config.model(Map.of())).isNull();
  }

  @Test
  public void usersMayChooseAModelOfEveryProviderUnlessConfiguredOtherwise() {
    assertThat(Config.providers(Map.of()).keySet()).containsExactly(Provider.Anthropic, Provider.OpenAi, Provider.Gemini);
    assertThat(Config.providers(Map.of("USER_LLM_PROVIDERS", "gemini, anthropic")))
        .containsExactly(Map.entry(Provider.Gemini, Provider.Gemini.uri()), Map.entry(Provider.Anthropic, Provider.Anthropic.uri()));
    assertThat(Config.providers(Map.of("USER_LLM_PROVIDERS", "none"))).isEmpty();
    assertThatThrownBy(() -> Config.providers(Map.of("USER_LLM_PROVIDERS", "elsewhere")))
        .hasMessage("Environment variable USER_LLM_PROVIDERS has an unknown provider: elsewhere");
  }

}
