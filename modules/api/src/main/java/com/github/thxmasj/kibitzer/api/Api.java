package com.github.thxmasj.kibitzer.api;

import static com.github.thxmasj.backend.core.Validated.invalid;
import static com.github.thxmasj.backend.core.Validated.valid;
import static com.github.thxmasj.backend.http.inbox.HttpInboxRequest.newEntity;
import static com.github.thxmasj.backend.http.inbox.HttpInboxRequest.parseEntityId;
import static com.github.thxmasj.kibitzer.Games.GameAccepted;
import static com.github.thxmasj.kibitzer.Games.GameLookedUp;
import static com.github.thxmasj.kibitzer.Games.GameReported;
import static com.github.thxmasj.kibitzer.Games.GameSubmitted;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.core.EntityType;
import com.github.thxmasj.backend.core.Validated;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.Masking;
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import com.github.thxmasj.backend.http.inbox.HttpInbox;
import com.github.thxmasj.backend.http.inbox.HttpInboxRequest;
import com.github.thxmasj.kibitzer.Games;
import com.github.thxmasj.kibitzer.Games.ModelChoice;
import com.github.thxmasj.kibitzer.Games.Submission;
import com.github.thxmasj.kibitzer.Language;
import com.github.thxmasj.kibitzer.LanguageModel;
import com.github.thxmasj.kibitzer.Pgn;
import com.github.thxmasj.kibitzer.Provider;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/// The HTTP API of kibitzer: its requests, which submit the games of the domain and look them up, and the responses
/// made of the answers of the games.
///
/// | Request                | Response                                                                             |
/// |------------------------|--------------------------------------------------------------------------------------|
/// | `POST /games`          | `202 Accepted`, with where to look the game up, or `400 Bad Request` if it isn't PGN |
/// | `GET /games/{id}`      | `200 OK` with the report of the game as JSON                                         |
/// | `GET /games/{id}/pgn`  | `200 OK` with the annotated game, or `409 Conflict` if it isn't analysed             |
///
/// A game posted may choose the model which sums it up, of a [Provider], by the headers `LLM-Provider`, `LLM-Model`
/// and `LLM-API-Key`, and the [Language] it is summed up in, by the header `Summary-Language` with its code, e.g. `pl`,
/// and is answered with `400 Bad Request` if a choice is wrong.
public final class Api {

  /// The header of a submission with the provider of the model the user chooses, e.g. `anthropic`
  private static final String ProviderHeader = "LLM-Provider";
  /// The header of a submission with the model the user chooses, if not the default model of the provider
  private static final String ModelHeader = "LLM-Model";
  /// The header of a submission with the user's API key of the provider, which is masked in the event log
  private static final String ApiKeyHeader = "LLM-API-Key";
  /// The header of a submission with the code of the language the user chooses to have the game summed up in, e.g. `no`
  private static final String LanguageHeader = "Summary-Language";

  private static final Pattern modelName = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/@-]{0,99}");
  private static final Pattern apiKey = Pattern.compile("[\\x21-\\x7e]{1,512}");

  private Api() {}

  /// The inbox of the API, e.g. for its diagrams, which seals the credentials of the models users choose with a random
  /// key, so that they can't be opened by another process
  public static HttpInbox inbox(Games games) {
    return inbox(games, Sealer.random());
  }

  /// The inbox of the API, whose entity types are those to create the state machine with: the requests, and the games
  /// they trigger events on
  ///
  /// @param sealer seals the credentials of the models users choose
  static HttpInbox inbox(Games games, Sealer sealer) {
    return HttpInbox.of(List.of(
        submission(games.entityType(), games.providers(), sealer),
        lookup(games.entityType()),
        pgnLookup(games.entityType())
    ));
  }

  /// A game posted, `POST /games`, with one game in PGN, and the model of a provider the user chooses with their key in
  /// the headers, if any, answered with `202 Accepted` and where to look it up. The key is masked in the event log, and
  /// sealed in the game.
  private static HttpInboxRequest<Submission> submission(EntityType game, Set<Provider> providers, Sealer sealer) {
    return HttpInboxRequest
        .matching(m -> m.method() == Method.POST && m.uri().getPath().equals("/games"))
        .contentParser(r -> submission(r, providers, sealer))
        .masking(Masking.requestHeaders(ApiKeyHeader))
        .process(GameSubmitted, game, r -> r.body(), newEntity())
        .response(GameAccepted, c -> json(
            202,
            "Accepted",
            Headers.of("Location", "/games/" + c.input(), "X-Correlation-Id", c.correlationId()),
            Map.of("id", c.input(), "status", Games.States.Analysing.name())
        ))
        .build("GameSubmission", UUID.fromString("a5c3e7b1-9d24-4f68-8e0a-4b2d6f9c1e73"));
  }

  /// The submission of a request, if its body is one game whose syntax is valid, the language it chooses, if any, is one
  /// of the languages, and the model it chooses, if any, is of one of the providers, with a key. Whether the moves are
  /// legal is told by the engine, and whether the key is right by the provider.
  static Validated<Submission> submission(HttpRequest<byte[]> request, Set<Provider> providers, Sealer sealer) {
    if (request.body() == null)
      return invalid("No game");
    String pgn = new String(request.body(), UTF_8);
    try {
      Pgn.read(pgn);
    } catch (IllegalArgumentException e) {
      return invalid(e.getMessage());
    }
    String languageCode = request.headerValue(LanguageHeader);
    languageCode = languageCode == null || languageCode.isBlank() ? null : languageCode.strip();
    if (languageCode != null && Language.of(languageCode) == null)
      return invalid("The language " + languageCode + " can't be chosen");
    String providerId = request.headerValue(ProviderHeader);
    if (providerId == null || providerId.isBlank())
      return valid(new Submission(pgn, null, languageCode));
    Provider provider = Provider.of(providerId.strip());
    if (provider == null || !providers.contains(provider))
      return invalid("The provider " + providerId.strip() + " can't be chosen");
    String model = request.headerValue(ModelHeader);
    model = model == null || model.isBlank() ? provider.defaultModel() : model.strip();
    if (model == null)
      return invalid("The model of " + provider.title() + " is required, in the header " + ModelHeader);
    if (!modelName.matcher(model).matches())
      return invalid("The model is not a model name: " + model);
    String key = request.headerValue(ApiKeyHeader);
    if (key == null || key.isBlank())
      return invalid("The API key of " + provider.title() + " is required, in the header " + ApiKeyHeader);
    key = key.strip();
    if (!apiKey.matcher(key).matches())
      return invalid("The API key is not a key");
    String credentials = sealer.seal(LanguageModel.credentials(provider.api(), key));
    return valid(new Submission(pgn, new ModelChoice(provider.id(), model, credentials), languageCode));
  }

  /// A lookup of a game, `GET /games/{id}`, answered with its report as JSON
  private static HttpInboxRequest<Void> lookup(EntityType game) {
    return HttpInboxRequest
        .matching(m -> m.method() == Method.GET && m.uri().getPath().matches("/games/[^/]+"))
        .noContent()
        .notStored()
        .process(GameLookedUp, game, parseEntityId("GET /games/([^/?]+)(\\?.*)?", 1))
        .response(GameReported, c -> json(200, "OK", Headers.of("X-Correlation-Id", c.correlationId()), c.input()))
        .build("GameLookup", UUID.fromString("f1b9d3a7-2c58-4e06-b4f8-9a7c1e5d3b29"));
  }

  /// A lookup of the annotated game, `GET /games/{id}/pgn`, answered with it in PGN, or `409 Conflict` if it is not
  /// analysed
  private static HttpInboxRequest<Void> pgnLookup(EntityType game) {
    return HttpInboxRequest
        .matching(m -> m.method() == Method.GET && m.uri().getPath().matches("/games/[^/]+/pgn"))
        .noContent()
        .notStored()
        .process(GameLookedUp, game, parseEntityId("GET /games/([^/?]+)/pgn(\\?.*)?", 1))
        .response(GameReported, c -> c.input().annotatedPgn() != null
            ? new HttpResponse<>(
                200,
                "OK",
                Headers.of("Content-Type", "application/x-chess-pgn;charset=UTF-8", "X-Correlation-Id", c.correlationId()),
                c.input().annotatedPgn().getBytes(UTF_8)
            )
            : json(409, "Conflict", Headers.of("X-Correlation-Id", c.correlationId()), Map.of(
                "status", c.input().status(),
                "error", c.input().error() != null ? c.input().error() : "The game is not analysed yet"
            )))
        .build("AnnotatedGameLookup", UUID.fromString("0c4e8a2f-6b19-4d75-9e3a-d1f7b5c9a284"));
  }

  private static HttpResponse<byte[]> json(int status, String reason, Headers headers, Object body) {
    return new HttpResponse<>(
        status,
        reason,
        headers.with("Content-Type", "application/json;charset=UTF-8"),
        DataType.objectMapper.writeValueAsString(body).getBytes(UTF_8)
    );
  }

}
