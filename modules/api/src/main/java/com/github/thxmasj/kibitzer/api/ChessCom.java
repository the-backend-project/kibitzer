package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/// The games of a player on chess.com, for the page to pick one from, read from the
/// [published data](https://support.chess.com/en/articles/9650547-published-data-api) of chess.com, which needs no
/// login. The API asks chess.com, rather than the page, so the page still talks only to the API. The games are served
/// apart from the inbox, as they aren't games of kibitzer until one is posted.
///
/// | Request                               | Response                                                              |
/// |---------------------------------------|-----------------------------------------------------------------------|
/// | `GET /chess.com/{user}/games`         | `200 OK` with the `months` the player has games in, the latest first  |
/// | `GET /chess.com/{user}/games/{yyyy}/{mm}` | `200 OK` with the `games` of the player that month, the latest first |
///
/// A user that isn't a player of chess.com is answered with `404 Not Found`, a name that can't be one with
/// `400 Bad Request`, and chess.com failing or refusing with `502 Bad Gateway`, each with the `error`.
final class ChessCom {

  /// chess.com asks the clients of its published data to say who they are, and refuses a client of no name
  static final String UserAgent = "kibitzer (+https://github.com/the-backend-project/kibitzer)";

  private static final Pattern months = Pattern.compile("/chess\\.com/([^/]+)/games");
  private static final Pattern month = Pattern.compile("/chess\\.com/([^/]+)/games/(\\d{4})/(\\d{2})");
  /// The names of the players of chess.com, of letters, digits, `_` and `-`
  private static final Pattern userName = Pattern.compile("[A-Za-z0-9_-]{1,50}");
  private static final Pattern archive = Pattern.compile(".*/games/(\\d{4})/(\\d{2})");
  private static final Pattern moves = Pattern.compile("(^|-|\\.+)\\d.*");
  private static final Duration timeout = Duration.ofSeconds(30);

  private final HttpClient client = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(10))
      .followRedirects(HttpClient.Redirect.NORMAL)
      .build();
  private final String uri;

  /// @param uri the base URI of the published data, `https://api.chess.com/pub` unless configured otherwise
  ChessCom(URI uri) {
    this.uri = uri.toString().replaceAll("/+$", "");
  }

  /// The response to the request, or null if it isn't one of the games of chess.com
  Mono<HttpResponse<byte[]>> respond(com.github.thxmasj.backend.http.HttpRequest<byte[]> request) {
    if (request.method() != Method.GET)
      return null;
    // The path as it is sent, so that an encoded slash is part of the name, which no name of a player has
    String path = request.uri().getRawPath();
    Matcher m;
    if ((m = months.matcher(path)).matches())
      return player(m.group(1), user -> fetch(user, "games/archives").map(json -> Map.of("months", months(json))));
    if ((m = month.matcher(path)).matches()) {
      String year = m.group(2), monthOfYear = m.group(3);
      return player(m.group(1), user -> fetch(user, "games/" + year + "/" + monthOfYear).map(json -> Map.of("games", games(user, json))));
    }
    return null;
  }

  private Mono<HttpResponse<byte[]>> player(String user, Function<String, Mono<Map<String, Object>>> answer) {
    if (!userName.matcher(user).matches())
      return Mono.just(json(400, "Bad Request", Map.of("error", "Not a user name of chess.com: " + user)));
    return answer.apply(user.toLowerCase())
        .map(body -> json(200, "OK", body))
        .onErrorResume(Failure.class, e -> Mono.just(json(e.status, e.status == 404 ? "Not Found" : "Bad Gateway", Map.of("error", e.getMessage()))));
  }

  /// The JSON of the published data of the player at the path, or a [Failure]
  private Mono<JsonNode> fetch(String user, String path) {
    var request = HttpRequest.newBuilder(URI.create(uri + "/player/" + user + "/" + path))
        .timeout(timeout)
        .header("User-Agent", UserAgent)
        .header("Accept", "application/json")
        .GET()
        .build();
    return Mono.fromFuture(() -> client.sendAsync(request, BodyHandlers.ofByteArray()))
        .onErrorMap(CompletionException.class, e -> e.getCause() != null ? e.getCause() : e)
        .onErrorMap(e -> !(e instanceof Failure), e -> new Failure(502, "chess.com can't be reached: " + e.getMessage()))
        .map(response -> switch (response.statusCode()) {
          case 200 -> json(response.body());
          case 404, 410 -> throw new Failure(404, "There is no player " + user + " on chess.com");
          default -> throw new Failure(502, "chess.com answered " + response.statusCode());
        });
  }

  private static JsonNode json(byte[] body) {
    try {
      return DataType.objectMapper.readTree(new String(body, UTF_8));
    } catch (RuntimeException e) {
      throw new Failure(502, "chess.com answered with no JSON");
    }
  }

  /// The months of the archives, as `yyyy/mm`, the latest first
  private static List<String> months(JsonNode json) {
    var result = new ArrayList<String>();
    for (JsonNode archiveUri : json.path("archives")) {
      Matcher m = archive.matcher(archiveUri.asString());
      if (m.matches())
        result.add(m.group(1) + "/" + m.group(2));
    }
    return result.reversed();
  }

  /// The games of standard chess of the month, the latest first, with what the page shows of them, and their PGN.
  /// Variants, such as Chess960, are left out, as the engine service analyses standard chess only.
  private static List<Map<String, Object>> games(String user, JsonNode json) {
    var result = new ArrayList<Map<String, Object>>();
    for (JsonNode game : json.path("games")) {
      String pgn = game.path("pgn").asString("");
      if (!game.path("rules").asString("chess").equals("chess") || pgn.isBlank())
        continue;
      var g = new LinkedHashMap<String, Object>();
      g.put("url", game.path("url").asString(null));
      g.put("endTime", game.path("end_time").asLong(0));
      g.put("timeClass", game.path("time_class").asString(null));
      g.put("timeControl", game.path("time_control").asString(null));
      g.put("rated", game.path("rated").asBoolean(false));
      g.put("white", player(game.path("white")));
      g.put("black", player(game.path("black")));
      g.put("color", game.path("white").path("username").asString("").equalsIgnoreCase(user) ? "white" : "black");
      g.put("opening", opening(game.path("eco").asString("")));
      g.put("pgn", pgn);
      result.add(g);
    }
    result.sort((a, b) -> Long.compare((long) b.get("endTime"), (long) a.get("endTime")));
    return result;
  }

  private static Map<String, Object> player(JsonNode player) {
    var p = new LinkedHashMap<String, Object>();
    p.put("username", player.path("username").asString(null));
    p.put("rating", player.path("rating").isNumber() ? player.path("rating").asInt() : null);
    p.put("result", player.path("result").asString(null));
    return p;
  }

  /// The name of the opening of chess.com's page of it, without the moves that follow it, e.g. `Modern Defense Three
  /// Pawns Attack` of `https://www.chess.com/openings/Modern-Defense-Three-Pawns-Attack-3...d6-4.Nc3`, or null if
  /// there is none
  static String opening(String uri) {
    int slash = uri.lastIndexOf("/openings/");
    if (slash < 0)
      return null;
    // The moves start with a move number, as a word of its own or after a word, e.g. Defense...6.cxd4
    String name = moves.matcher(uri.substring(slash + "/openings/".length())).replaceFirst("").replace('-', ' ').strip();
    return name.isEmpty() ? null : name;
  }

  private static HttpResponse<byte[]> json(int status, String reason, Object body) {
    return new HttpResponse<>(
        status,
        reason,
        Headers.of("Content-Type", "application/json;charset=UTF-8", "Cache-Control", "private, max-age=60"),
        DataType.objectMapper.writeValueAsString(body).getBytes(UTF_8)
    );
  }

  /// chess.com has no such player, or failed or refused to answer, with the status to answer with
  private static final class Failure extends RuntimeException {

    private final int status;

    Failure(int status, String message) {
      super(message, null, false, false);
      this.status = status;
    }

  }

}
