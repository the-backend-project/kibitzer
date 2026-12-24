package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.thxmasj.backend.core.Validated;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.kibitzer.Games.Submission;
import com.github.thxmasj.kibitzer.Provider;
import java.net.URI;
import java.util.Set;
import org.junit.jupiter.api.Test;

public class ApiTest {

  private static final String game = "1. e4 e5 *";
  private static final Sealer sealer = Sealer.random();
  private static final Set<Provider> providers = Set.of(Provider.Anthropic, Provider.Gemini);

  @Test
  public void aGameWithoutAProviderIsSummedUpByTheModelConfigured() {
    Submission submission = submission(Headers.of()).validValue();
    assertThat(submission.pgn()).isEqualTo(game);
    assertThat(submission.model()).isNull();
    assertThat(submission.language()).isNull();
  }

  @Test
  public void theLanguageChosenIsOfTheGame() {
    assertThat(submission(Headers.of("Summary-Language", "pl")).validValue().language()).isEqualTo("pl");
    Submission submission = submission(Headers.of("Summary-Language", " en ", "LLM-Provider", "anthropic", "LLM-API-Key", "k")).validValue();
    assertThat(submission.language()).isEqualTo("en");
    assertThat(submission.model().provider()).isEqualTo("anthropic");
  }

  @Test
  public void aLanguageNotOfferedIsRefused() {
    assertThat(submission(Headers.of("Summary-Language", "de")).isInvalid()).isTrue();
    assertThat(submission(Headers.of("Summary-Language", "Norwegian")).isInvalid()).isTrue();
  }

  @Test
  public void theKeyOfTheModelChosenIsSealed() {
    Submission submission = submission(Headers.of("LLM-Provider", "anthropic", "LLM-API-Key", "sk-ant-1")).validValue();
    assertThat(submission.model().provider()).isEqualTo("anthropic");
    assertThat(submission.model().model()).isEqualTo("claude-opus-5-5");
    assertThat(submission.model().credentials()).doesNotContain("sk-ant-1");
    assertThat(sealer.open(submission.model().credentials())).isEqualTo(Headers.of("x-api-key", "sk-ant-1"));
    assertThat(submission.model().toString()).doesNotContain(submission.model().credentials());
  }

  @Test
  public void aModelMustBeNamedForAProviderWithoutADefault() {
    assertThat(submission(Headers.of("LLM-Provider", "gemini", "LLM-API-Key", "k")).isInvalid()).isTrue();
    Submission submission = submission(Headers.of("LLM-Provider", "gemini", "LLM-Model", "gemini-pro", "LLM-API-Key", "k")).validValue();
    assertThat(submission.model().model()).isEqualTo("gemini-pro");
    assertThat(sealer.open(submission.model().credentials())).isEqualTo(Headers.of("Authorization", "Bearer k"));
  }

  @Test
  public void aProviderNotOfferedAKeyMissingOrAWrongModelIsRefused() {
    assertThat(submission(Headers.of("LLM-Provider", "openai", "LLM-Model", "m", "LLM-API-Key", "k")).isInvalid()).isTrue();
    assertThat(submission(Headers.of("LLM-Provider", "somewhere", "LLM-API-Key", "k")).isInvalid()).isTrue();
    assertThat(submission(Headers.of("LLM-Provider", "anthropic")).isInvalid()).isTrue();
    assertThat(submission(Headers.of("LLM-Provider", "anthropic", "LLM-Model", "a model", "LLM-API-Key", "k")).isInvalid()).isTrue();
    assertThat(submission(Headers.of("LLM-Provider", "anthropic", "LLM-API-Key", "two words")).isInvalid()).isTrue();
  }

  private static Validated<Submission> submission(Headers headers) {
    var request = new HttpRequest<>(Method.POST, URI.create("http://localhost/games"), headers, game.getBytes(UTF_8));
    return Api.submission(request, providers, sealer);
  }

}
