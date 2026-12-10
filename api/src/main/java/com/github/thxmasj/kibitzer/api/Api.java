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
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import com.github.thxmasj.backend.http.inbox.HttpInbox;
import com.github.thxmasj.backend.http.inbox.HttpInboxRequest;
import com.github.thxmasj.kibitzer.Games;
import com.github.thxmasj.kibitzer.Pgn;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/// The HTTP API of kibitzer: its requests, which submit the games of the domain and look them up, and the responses
/// made of the answers of the games.
///
/// | Request                | Response                                                                             |
/// |------------------------|--------------------------------------------------------------------------------------|
/// | `POST /games`          | `202 Accepted`, with where to look the game up, or `400 Bad Request` if it isn't PGN |
/// | `GET /games/{id}`      | `200 OK` with the report of the game as JSON                                         |
/// | `GET /games/{id}/pgn`  | `200 OK` with the annotated game, or `409 Conflict` if it isn't analysed             |
public final class Api {

  private Api() {}

  /// The inbox of the API, whose entity types are those to create the state machine with: the requests, and the games
  /// they trigger events on
  public static HttpInbox inbox(Games games) {
    return HttpInbox.of(List.of(submission(games.entityType()), lookup(games.entityType()), pgnLookup(games.entityType())));
  }

  /// A game posted, `POST /games`, with one game in PGN, answered with `202 Accepted` and where to look it up
  private static HttpInboxRequest<String> submission(EntityType game) {
    return HttpInboxRequest
        .matching(m -> m.method() == Method.POST && m.uri().getPath().equals("/games"))
        .contentParser(Api::pgn)
        .process(GameSubmitted, game, r -> r.body(), newEntity())
        .response(GameAccepted, c -> json(
            202,
            "Accepted",
            Headers.of("Location", "/games/" + c.input(), "X-Correlation-Id", c.correlationId()),
            Map.of("id", c.input(), "status", Games.States.Analysing.name())
        ))
        .build("GameSubmission", UUID.fromString("a5c3e7b1-9d24-4f68-8e0a-4b2d6f9c1e73"));
  }

  /// The PGN of a request, if it is one game whose syntax is valid. Whether its moves are legal is told by the engine.
  private static Validated<String> pgn(HttpRequest<byte[]> request) {
    if (request.body() == null)
      return invalid("No game");
    String pgn = new String(request.body(), UTF_8);
    try {
      Pgn.read(pgn);
      return valid(pgn);
    } catch (IllegalArgumentException e) {
      return invalid(e.getMessage());
    }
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
