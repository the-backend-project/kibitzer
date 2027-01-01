package com.github.thxmasj.kibitzer;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.thxmasj.kibitzer.LanguageModel.Summary;
import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

public class LanguageModelTest {

  private static final Analysis analysis = new Analysis(
      "Stockfish 19", 18, Map.of("White", "A", "Black", "B"), "1-0", List.of(),
      new Analysis.Side(95, 10, 0, 0, 0, 0, 0), new Analysis.Side(95, 10, 0, 0, 0, 0, 0), "1. e4 1-0\n", null
  );

  @Test
  public void theMessagesApiOfAnthropicIsAskedWithTheKeyOutsideTheMessage() {
    var model = new LanguageModel(LanguageModel.Anthropic, URI.create("https://api.anthropic.com"), "claude-opus-5-5", "secret", "English", 16000);
    assertThat(model.credentials()).isEqualTo(Headers.of("x-api-key", "secret"));

    var request = model.request(analysis);
    assertThat(request.uri()).isEqualTo(URI.create("https://api.anthropic.com/v1/messages"));
    assertThat(request.headerValue("anthropic-version")).isEqualTo("2026-10-21");
    assertThat(request.headers().contains("x-api-key")).isFalse();
    JsonNode body = DataType.objectMapper.readTree(request.body());
    assertThat(body.path("model").asString()).isEqualTo("claude-opus-5-5");
    assertThat(body.path("fallbacks").asString()).isEqualTo("default");
    assertThat(body.path("system").asString()).contains("chess coach").contains("in English");
    assertThat(body.path("messages").path(0).path("content").asString())
        .contains("White A").contains("Neither side made an inaccuracy").contains("1. e4 1-0");
    assertThat(request.body()).doesNotContain("secret");
  }

  @Test
  public void theModelIsAskedToWriteInTheLanguageChosen() {
    var model = new LanguageModel(LanguageModel.OpenAi, URI.create("http://localhost:11434/v1"), "qwen3:14b", null, "Norwegian", 1000);
    var polish = model.in(Language.Polish.title());
    assertThat(polish).isEqualTo(new LanguageModel(LanguageModel.OpenAi, URI.create("http://localhost:11434/v1"), "qwen3:14b", null, "Polish", 1000));
    assertThat(polish.systemPrompt()).contains("in Polish");
    assertThat(Language.of("pl")).isEqualTo(Language.Polish);
    assertThat(Language.of("no")).isEqualTo(Language.Norwegian);
    assertThat(Language.of("sv")).isNull();
  }

  @Test
  public void theSectionsAreNamedInTheLanguageChosen() {
    var model = new LanguageModel(LanguageModel.OpenAi, URI.create("http://localhost:11434/v1"), "qwen3:14b", null, "Norwegian", 1000);
    assertThat(model.systemPrompt())
        .contains("**Oversikt**", "**Hva gikk bra**", "**Hva gikk galt**", "**Hva kan forbedres**", "the headings too")
        .doesNotContain("**Overview**", "**What went well**", "translated");
    assertThat(model.in(Language.Polish.title()).systemPrompt())
        .contains("**Przegląd**", "**Co poszło dobrze**", "**Co poszło źle**", "**Co poprawić**")
        .doesNotContain("**Overview**");
    assertThat(model.in(Language.English.title()).systemPrompt())
        .contains("**Overview**", "**What went well**", "**What went wrong**", "**What to improve**")
        .doesNotContain("translated");
    // A language configured which can't be chosen has the headings translated by the model
    assertThat(model.in("German").systemPrompt()).contains("in German", "**Overview**", "with these headings translated into German");
  }

  @Test
  public void theTextOfTheResponseIsTheSummary() {
    assertThat(LanguageModel.parse(response(200, """
        {"model": "claude-opus-5-5", "stop_reason": "end_turn",
         "content": [{"type": "thinking", "thinking": ""}, {"type": "text", "text": "A fine game."}]}
        """)).validValue()).isEqualTo(new Summary("claude-opus-5-5", "A fine game.", "end_turn"));
    assertThat(LanguageModel.parse(response(200, """
        {"model": "claude-opus-5-5", "stop_reason": "refusal", "content": []}
        """)).validValue().text()).isEqualTo("The model declined to sum up the game.");
    assertThat(LanguageModel.parse(response(529, "{}")).isInvalid()).isTrue();
    assertThat(LanguageModel.isTransient(529)).isTrue();
    assertThat(LanguageModel.isTransient(401)).isFalse();
  }

  @Test
  public void theResponseOfTheChatCompletionsApiIsToldByItsChoices() {
    assertThat(LanguageModel.parse(response(200, """
        {"model": "gemini-x", "choices": [{"message": {"content": "<think>Hm.</think> Good."}, "finish_reason": "stop"}]}
        """)).validValue()).isEqualTo(new Summary("gemini-x", "Good.", "stop"));
  }

  @Test
  public void theKeyOfAUserIsSentAsTheApiOfTheProviderWantsIt() {
    assertThat(LanguageModel.credentials(Provider.Anthropic.api(), "k")).isEqualTo(Headers.of("x-api-key", "k"));
    assertThat(LanguageModel.credentials(Provider.Gemini.api(), "k")).isEqualTo(Headers.of("Authorization", "Bearer k"));
    assertThat(LanguageModel.credentials(Provider.OpenAi.api(), null)).isEqualTo(Headers.of());
  }

  private static HttpResponse<byte[]> response(int status, String body) {
    return new HttpResponse<>(status, "", Headers.of(), body.getBytes(UTF_8));
  }

}
