package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/// A site whose games the page picks from, such as the games of a player of chess.com or Lichess, or the games of the
/// opening explorer of Lichess. The API asks the site, rather than the page, so the page still talks only to the API.
/// The games are served apart from the inbox, as they aren't games of kibitzer until one is posted.
///
/// A user that isn't a player of the site is answered with `404 Not Found`, a name that can't be one with
/// `400 Bad Request`, and the site failing or refusing with `502 Bad Gateway`, each with the `error`.
abstract sealed class GameSite permits ChessCom, Lichess, LichessExplorer {

  /// The sites ask their clients to say who they are, and chess.com refuses a client of no name
  static final String UserAgent = "kibitzer (+https://github.com/the-backend-project/kibitzer)";

  private static final Duration timeout = Duration.ofSeconds(30);

  private final HttpClient client = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(10))
      .followRedirects(HttpClient.Redirect.NORMAL)
      .build();
  private final String name;
  private final Pattern userName;
  /// The base URI of the site's API, without a trailing slash
  final String uri;

  /// @param name     the name of the site, as the errors name it
  /// @param userName the names its players may have
  /// @param uri      the base URI of its API
  GameSite(String name, Pattern userName, URI uri) {
    this.name = name;
    this.userName = userName;
    this.uri = uri.toString().replaceAll("/+$", "");
  }

  /// The response to the request, or null if it isn't one of the games of the site
  abstract Mono<HttpResponse<byte[]>> respond(com.github.thxmasj.backend.http.HttpRequest<byte[]> request);

  /// The answer for the player, as JSON, or the [Failure] that the user isn't one
  final Mono<HttpResponse<byte[]>> player(String user, Function<String, Mono<Map<String, Object>>> answer) {
    if (!userName.matcher(user).matches())
      return Mono.just(error(new Failure(400, "Not a user name of " + name + ": " + user)));
    return answer(answer.apply(user.toLowerCase()));
  }

  /// The answer as JSON, or the [Failure] it ends in
  final Mono<HttpResponse<byte[]>> answer(Mono<Map<String, Object>> answer) {
    return answer
        .map(body -> json(200, "OK", body))
        .onErrorResume(Failure.class, e -> Mono.just(error(e)));
  }

  /// The failure as JSON, with its `error`
  static HttpResponse<byte[]> error(Failure failure) {
    String reason = switch (failure.status) {
      case 400 -> "Bad Request";
      case 404 -> "Not Found";
      case 503 -> "Service Unavailable";
      default -> "Bad Gateway";
    };
    return json(failure.status, reason, Map.of("error", failure.getMessage()));
  }

  /// The body of the site's answer to a GET of the URI, or a [Failure]: `404 Not Found` for a status of `notFound`,
  /// that the user isn't a player of the site
  final Mono<byte[]> fetch(String user, URI uri, String accept, int... notFound) {
    return get(uri, accept, Map.of()).map(response -> {
      if (response.statusCode() == 200)
        return response.body();
      for (int status : notFound)
        if (response.statusCode() == status)
          throw new Failure(404, "There is no player " + user + " on " + name);
      throw failure(response.statusCode());
    });
  }

  /// The site's answer to a GET of the URI, with the headers, of any status, or a [Failure] that the site can't be
  /// reached
  final Mono<java.net.http.HttpResponse<byte[]>> get(URI uri, String accept, Map<String, String> headers) {
    var builder = HttpRequest.newBuilder(uri)
        .timeout(timeout)
        .header("User-Agent", UserAgent)
        .header("Accept", accept);
    headers.forEach(builder::header);
    var request = builder.GET().build();
    return Mono.fromFuture(() -> client.sendAsync(request, BodyHandlers.ofByteArray()))
        .onErrorMap(CompletionException.class, e -> e.getCause() != null ? e.getCause() : e)
        .onErrorMap(e -> !(e instanceof Failure), e -> new Failure(502, name + " can't be reached: " + e.getMessage()));
  }

  /// The failure of a status other than `200 OK` or of no such player
  Failure failure(int status) {
    return new Failure(502, name + " answered " + status);
  }

  /// The JSON of the text, or a [Failure] if it isn't JSON
  final JsonNode json(String text) {
    try {
      return DataType.objectMapper.readTree(text);
    } catch (RuntimeException e) {
      throw new Failure(502, name + " answered with no JSON");
    }
  }

  private static HttpResponse<byte[]> json(int status, String reason, Object body) {
    return new HttpResponse<>(
        status,
        reason,
        Headers.of("Content-Type", "application/json;charset=UTF-8", "Cache-Control", "private, max-age=60"),
        DataType.objectMapper.writeValueAsString(body).getBytes(UTF_8)
    );
  }

  static String text(byte[] body) {
    return new String(body, UTF_8);
  }

  /// The site has no such player, or failed or refused to answer, with the status to answer with
  static final class Failure extends RuntimeException {

    private final int status;

    Failure(int status, String message) {
      super(message, null, false, false);
      this.status = status;
    }

  }

}
