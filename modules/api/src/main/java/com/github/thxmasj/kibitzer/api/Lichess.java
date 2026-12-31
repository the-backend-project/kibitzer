package com.github.thxmasj.kibitzer.api;

import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/// The games of a player on Lichess, for the page to pick one from, read from the
/// [export of the games of a user](https://lichess.org/api#tag/Games/operation/apiGamesUser) of Lichess, which needs
/// no login, a page of the latest games at a time.
///
/// | Request                                | Response                                                                  |
/// |----------------------------------------|---------------------------------------------------------------------------|
/// | `GET /lichess/{user}/games`            | `200 OK` with the latest `games` of the player, and `until` for the older |
/// | `GET /lichess/{user}/games?until={ms}` | `200 OK` with the `games` of the player begun before then                 |
///
/// The games are as those of [ChessCom], with the results named as chess.com names them, so that the page shows both
/// alike. `until` is left out when there are no older games. The errors are those of [GameSite], and Lichess limiting
/// the requests is `502 Bad Gateway` too.
final class Lichess extends GameSite {

  /// The games of a page, which Lichess sends at some 20 a second to a client that isn't logged in
  static final int PageSize = 50;

  private static final Pattern games = Pattern.compile("/lichess/([^/]+)/games");
  /// The names of the players of Lichess, of letters, digits, `_` and `-`
  private static final Pattern userName = Pattern.compile("[A-Za-z0-9_-]{2,30}");
  private static final Pattern until = Pattern.compile("(?:^|&)until=(\\d{1,15})(?:&|$)");
  /// The ratings of Lichess of standard chess, which leave the variants, such as Chess960, out
  private static final String standard = "ultraBullet,bullet,blitz,rapid,classical,correspondence";
  /// The ends of games that were never played
  private static final Set<String> unplayed = Set.of("created", "started", "aborted", "noStart");

  /// @param uri the base URI of Lichess, `https://lichess.org` unless configured otherwise
  Lichess(URI uri) {
    super("Lichess", userName, uri);
  }

  @Override
  Mono<HttpResponse<byte[]>> respond(com.github.thxmasj.backend.http.HttpRequest<byte[]> request) {
    if (request.method() != Method.GET)
      return null;
    // The path as it is sent, so that an encoded slash is part of the name, which no name of a player has
    Matcher m = games.matcher(request.uri().getRawPath());
    if (!m.matches())
      return null;
    String query = request.uri().getRawQuery();
    Matcher u = until.matcher(query != null ? query : "");
    String before = u.find() ? "&until=" + u.group(1) : "";
    return player(m.group(1), user -> fetch(
        user,
        URI.create(uri + "/api/games/user/" + user + "?max=" + PageSize + "&perfType=" + standard + "&pgnInJson=true&opening=true" + before),
        "application/x-ndjson",
        404
    ).map(body -> page(user, text(body))));
  }

  @Override
  Failure failure(int status) {
    return status == 429 ? new Failure(502, "Lichess is busy: try again in a minute") : super.failure(status);
  }

  /// The played games of standard chess of the page, the latest first, as Lichess sends them, with what the page shows
  /// of them, and their PGN, and `until` for the older games, if the page is full
  private Map<String, Object> page(String user, String ndjson) {
    var result = new ArrayList<Map<String, Object>>();
    int lines = 0;
    long earliest = Long.MAX_VALUE;
    for (String line : ndjson.split("\n")) {
      if (line.isBlank())
        continue;
      JsonNode game = json(line);
      lines++;
      earliest = Math.min(earliest, game.path("createdAt").asLong(Long.MAX_VALUE));
      String pgn = game.path("pgn").asString("");
      if (!game.path("variant").asString("standard").equals("standard") || unplayed.contains(game.path("status").asString("")) || pgn.isBlank())
        continue;
      result.add(game(user, game, pgn));
    }
    var page = new LinkedHashMap<String, Object>();
    page.put("games", result);
    if (lines >= PageSize && earliest != Long.MAX_VALUE)
      page.put("until", earliest);
    return page;
  }

  private static Map<String, Object> game(String user, JsonNode game, String pgn) {
    JsonNode white = game.path("players").path("white"), black = game.path("players").path("black");
    String winner = game.path("winner").asString(null), status = game.path("status").asString("");
    var g = new LinkedHashMap<String, Object>();
    g.put("url", "https://lichess.org/" + game.path("id").asString(""));
    g.put("endTime", game.path("lastMoveAt").asLong(game.path("createdAt").asLong(0)) / 1000);
    g.put("timeClass", timeClass(game.path("speed").asString(null)));
    g.put("timeControl", timeControl(game));
    g.put("rated", game.path("rated").asBoolean(false));
    g.put("white", player(white, result("white", winner, status)));
    g.put("black", player(black, result("black", winner, status)));
    g.put("color", white.path("user").path("id").asString("").equals(user) ? "white" : "black");
    g.put("opening", game.path("opening").path("name").asString(null));
    g.put("pgn", pgn);
    return g;
  }

  /// The time class of chess.com of the speed of Lichess, which has the classical games too
  static String timeClass(String speed) {
    return switch (speed) {
      case "ultraBullet" -> "bullet";
      case "correspondence" -> "daily";
      case null -> null;
      default -> speed;
    };
  }

  /// The time control as chess.com writes it, e.g. 180 for 3 minutes, 180+2 with 2 seconds a move, or 1/86400 for a
  /// day a move, or null for games of no time limit
  static String timeControl(JsonNode game) {
    JsonNode clock = game.path("clock");
    if (clock.path("initial").isNumber()) {
      int increment = clock.path("increment").asInt(0);
      return clock.path("initial").asInt() + (increment > 0 ? "+" + increment : "");
    }
    if (game.path("daysPerTurn").isNumber())
      return "1/" + game.path("daysPerTurn").asInt() * 86400;
    return null;
  }

  /// The result of the player of the color as chess.com names it: `win`, a way to lose, such as `resigned`, or a way to
  /// draw, such as `agreed`
  static String result(String color, String winner, String status) {
    if (color.equals(winner))
      return "win";
    if (winner != null)
      return switch (status) {
        case "mate" -> "checkmated";
        case "resign" -> "resigned";
        case "outoftime" -> "timeout";
        case "timeout" -> "abandoned";
        default -> "lose";
      };
    return switch (status) {
      case "stalemate" -> "stalemate";
      case "outoftime" -> "timevsinsufficient";
      case "insufficientMaterialClaim" -> "insufficient";
      default -> "agreed";
    };
  }

  /// The player as chess.com has them, a computer of Lichess named by its level
  private static Map<String, Object> player(JsonNode player, String result) {
    var p = new LinkedHashMap<String, Object>();
    p.put("username", player.path("user").path("name").asString(player.path("aiLevel").isNumber() ? "Stockfish level " + player.path("aiLevel").asInt() : null));
    p.put("rating", player.path("rating").isNumber() ? player.path("rating").asInt() : null);
    p.put("result", result);
    return p;
  }

}
