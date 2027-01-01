package com.github.thxmasj.kibitzer;

import static com.github.thxmasj.backend.core.Validated.invalid;
import static com.github.thxmasj.backend.core.Validated.valid;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.thxmasj.kibitzer.Analysis.Classification;
import com.github.thxmasj.kibitzer.Analysis.Move;
import com.github.thxmasj.kibitzer.Analysis.Side;
import com.github.thxmasj.kibitzer.Language.Section;
import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.core.Validated;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/// The language model which sums up the analysis of a game: what each side did well and badly, and what to improve.
/// It is reached over HTTP by an outbox, with one of two APIs:
///
/// - `anthropic`: the Messages API of Anthropic, for Claude, online.
/// - `openai`: the Chat Completions API of OpenAI, which models run locally also offer, e.g. by Ollama, llama.cpp,
///   LM Studio or vLLM, and many providers online.
///
/// The API key isn't in the requests, which are stored in the event log, but added by the HTTP client of the outbox:
/// the key of the model configured as each request is sent, and the key of a user, which a request has sealed in the
/// header [#CredentialsHeader], opened as it is sent.
///
/// @param api       the API, `anthropic` or `openai`
/// @param uri       the base URI of the API, e.g. `https://api.anthropic.com` or `http://localhost:11434/v1`
/// @param model     the model, e.g. `claude-opus-5-5` or `qwen3:14b`
/// @param apiKey    the API key, or null for none, e.g. for a local model
/// @param language  the language the summary is written in, e.g. `English` or `Norwegian`
/// @param maxTokens the most tokens the model may answer with
public record LanguageModel(String api, URI uri, String model, String apiKey, String language, int maxTokens) {

  public static final String Anthropic = "anthropic";
  public static final String OpenAi = "openai";
  /// The header of a request with the credentials of a user's model, sealed by the API, which the HTTP client of the
  /// outbox replaces with the headers of the credentials as it sends the request
  public static final String CredentialsHeader = "Kibitzer-Credentials";

  /// The summary of a game
  ///
  /// @param model      the model which wrote it, as the API tells
  /// @param text       the summary, in Markdown
  /// @param stopReason why the model stopped, e.g. `end_turn`, `stop`, `max_tokens` or `refusal`
  public record Summary(String model, String text, String stopReason) {}

  public LanguageModel {
    if (!api.equals(Anthropic) && !api.equals(OpenAi))
      throw new IllegalArgumentException("The API of the language model is " + Anthropic + " or " + OpenAi + ", not " + api);
  }

  /// The model writing in the language, e.g. `Polish`
  LanguageModel in(String language) {
    return new LanguageModel(api, uri, model, apiKey, language, maxTokens);
  }

  /// The headers the HTTP client adds to every request, with the API key, which are not stored
  public Headers credentials() {
    return credentials(api, apiKey);
  }

  /// The headers of the credentials of an API with the key, or none if the key is null
  public static Headers credentials(String api, String apiKey) {
    if (apiKey == null)
      return Headers.of();
    return api.equals(Anthropic) ? Headers.of("x-api-key", apiKey) : Headers.of("Authorization", "Bearer " + apiKey);
  }

  /// The request summing up the analysis
  HttpRequest<String> request(Analysis analysis) {
    var body = new LinkedHashMap<String, Object>();
    body.put("model", model);
    body.put("max_tokens", maxTokens);
    if (api.equals(Anthropic)) {
      body.put("system", systemPrompt());
      body.put("messages", List.of(Map.of("role", "user", "content", userPrompt(analysis))));
      var headers = Headers.of("Content-Type", "application/json", "anthropic-version", "2026-10-21");
      if (hasFallbacks()) {
        // If the model declines, the request is run again on a model of the API's choice in the same call
        body.put("fallbacks", "default");
        headers = headers.with("anthropic-beta", "server-side-fallback-2026-07-01");
      }
      return HttpRequest.create(Method.POST, resolve("v1/messages"), headers, DataType.objectMapper.writeValueAsString(body));
    }
    body.put("messages", List.of(
        Map.of("role", "system", "content", systemPrompt()),
        Map.of("role", "user", "content", userPrompt(analysis))
    ));
    return HttpRequest.create(
        Method.POST,
        resolve("chat/completions"),
        Headers.of("Content-Type", "application/json"),
        DataType.objectMapper.writeValueAsString(body)
    );
  }

  /// Whether the model takes the server-side fallbacks of the Messages API, which the latest models do
  private boolean hasFallbacks() {
    return model.startsWith("claude-opus-5") || model.startsWith("claude-fable-5") || model.equals("claude-sonnet-5-5");
  }

  private URI resolve(String path) {
    String base = uri.toString();
    return URI.create(base.endsWith("/") ? base + path : base + "/" + path);
  }

  /// The summary of a successful response of either API, told apart by their content, or why the response is invalid
  static Validated<Summary> parse(HttpResponse<byte[]> response) {
    if (response.statusCode() != 200)
      return invalid("Status " + response.statusCode());
    if (response.body() == null)
      return invalid("No body");
    JsonNode json;
    try {
      json = DataType.objectMapper.readTree(new String(response.body(), UTF_8));
    } catch (JacksonException e) {
      return invalid("Not JSON: " + e.getOriginalMessage());
    }
    String responseModel = json.path("model").asString(null);
    if (!json.has("choices")) {
      String stopReason = json.path("stop_reason").asString(null);
      String text = "";
      for (JsonNode block : json.path("content"))
        if (block.path("type").asString("").equals("text"))
          text += block.path("text").asString("");
      if ("refusal".equals(stopReason) && text.isBlank())
        text = "The model declined to sum up the game.";
      return text.isBlank() ? invalid("No text in the response") : valid(new Summary(responseModel, text.strip(), stopReason));
    }
    JsonNode choice = json.path("choices").path(0);
    String text = choice.path("message").path("content").asString("");
    // A reasoning model run locally may give its reasoning in the content
    text = text.replaceAll("(?s)<think>.*?</think>", "").strip();
    return text.isBlank() ? invalid("No text in the response") : valid(new Summary(responseModel, text, choice.path("finish_reason").asString(null)));
  }

  /// Whether a response the outbox can't parse is worth sending the request again for: a rate limit, an overloaded
  /// API or a server error, but not e.g. a wrong API key
  static boolean isTransient(int status) {
    return status == 408 || status == 409 || status == 429 || status >= 500;
  }

  /// The instructions to the model, which names the sections by their headings in the language, if it is one of the
  /// [Language]s, or else asks for the English headings to be translated, as the model keeps the headings it is given
  String systemPrompt() {
    Language known = Language.ofTitle(language);
    Language headings = known != null ? known : Language.English;
    return """
        You are an experienced chess coach. You are given a game with Stockfish's analysis of every move. Sum up the \
        game for the players, in %1$s, in Markdown, in at most 500 words, with these sections, %2$s:

        1. **%3$s**: the opening, how the game went and what decided it.
        2. **%4$s**: the strong moves and good decisions of each side.
        3. **%5$s**: the inaccuracies, mistakes, misses and blunders that mattered, with the move \
        played, the better move and why it was better. A miss is a move that didn't make use of the opponent's \
        mistake.
        4. **%6$s**: two or three concrete things each player should work on, from the patterns in the \
        game.

        Write all of it in %1$s, the headings too. Base everything on the analysis: don't make up moves or \
        evaluations. Give moves in standard algebraic notation with their move numbers, e.g. 14...Nxe4. The \
        evaluations are in pawns from white's side.""".formatted(
        language,
        known != null ? "with these headings" : "with these headings translated into " + language,
        headings.heading(Section.Overview),
        headings.heading(Section.WentWell),
        headings.heading(Section.WentWrong),
        headings.heading(Section.ToImprove)
    );
  }

  String userPrompt(Analysis analysis) {
    var prompt = new StringBuilder();
    prompt.append("Game: ").append(describe(analysis.tags())).append('\n');
    prompt.append("Result: ").append(analysis.result()).append('\n');
    prompt.append("Analysed by ").append(analysis.engine()).append(" to depth ").append(analysis.depth()).append(".\n\n");
    prompt.append("White: ").append(describe(analysis.white())).append('\n');
    prompt.append("Black: ").append(describe(analysis.black())).append("\n\n");
    List<String> brilliants = new ArrayList<>();
    List<String> errors = new ArrayList<>();
    for (Move move : analysis.moves())
      if (move.classification() == Classification.Brilliant)
        brilliants.add("- " + move.moveNumber() + (move.white() ? ". " : "... ") + move.san() + ": brilliant, a piece sacrifice"
            + ", evaluation after the move " + move.evaluation());
      else if (List.of(Classification.Inaccuracy, Classification.Mistake, Classification.Miss, Classification.Blunder).contains(move.classification()))
        errors.add("- " + move.moveNumber() + (move.white() ? ". " : "... ") + move.san() + ": " + move.classification().name().toLowerCase()
            + ", " + move.best() + " was best, evaluation after the move " + move.evaluation()
            + ", lost " + move.winChanceLoss() + " percentage points of winning chance");
    if (!brilliants.isEmpty())
      prompt.append("The brilliant moves:\n").append(String.join("\n", brilliants)).append('\n');
    prompt.append(errors.isEmpty() ? "Neither side made an inaccuracy, mistake, miss or blunder.\n" : "The inaccuracies, mistakes, misses and blunders:\n" + String.join("\n", errors) + "\n");
    prompt.append("\nThe annotated game:\n\n").append(analysis.annotatedPgn());
    return prompt.toString();
  }

  private static String describe(Map<String, String> tags) {
    return tags.entrySet().stream()
        .filter(e -> List.of("White", "Black", "WhiteElo", "BlackElo", "Event", "Date", "Opening", "ECO", "TimeControl").contains(e.getKey()))
        .map(e -> e.getKey() + " " + e.getValue())
        .collect(Collectors.joining(", "));
  }

  private static String describe(Side side) {
    return "accuracy " + side.accuracy() + "%, average centipawn loss " + side.averageCentipawnLoss() + ", "
        + side.inaccuracies() + " inaccuracies, " + side.mistakes() + " mistakes, " + side.misses() + " misses, " + side.blunders() + " blunders, "
        + side.brilliants() + " brilliant moves";
  }

}
