package com.github.thxmasj.kibitzer.api;

import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/// The games of a player on chess.com, for the page to pick one from, read from the
/// [published data](https://support.chess.com/en/articles/9650547-published-data-api) of chess.com, which needs no
/// login, a month at a time, as chess.com publishes them.
///
/// | Request                               | Response                                                              |
/// |---------------------------------------|-----------------------------------------------------------------------|
/// | `GET /chess.com/{user}/games`         | `200 OK` with the `months` the player has games in, the latest first  |
/// | `GET /chess.com/{user}/games/{yyyy}/{mm}` | `200 OK` with the `games` of the player that month, the latest first |
///
/// The errors are those of [GameSite].
final class ChessCom extends GameSite {

  private static final Pattern months = Pattern.compile("/chess\\.com/([^/]+)/games");
  private static final Pattern month = Pattern.compile("/chess\\.com/([^/]+)/games/(\\d{4})/(\\d{2})");
  /// The names of the players of chess.com, of letters, digits, `_` and `-`
  private static final Pattern userName = Pattern.compile("[A-Za-z0-9_-]{1,50}");
  private static final Pattern archive = Pattern.compile(".*/games/(\\d{4})/(\\d{2})");
  private static final Pattern moves = Pattern.compile("(^|-|\\.+)\\d.*");

  /// @param uri the base URI of the published data, `https://api.chess.com/pub` unless configured otherwise
  ChessCom(URI uri) {
    super("chess.com", userName, uri);
  }

  @Override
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

  /// The JSON of the published data of the player at the path, or a [Failure]
  private Mono<JsonNode> fetch(String user, String path) {
    return fetch(user, URI.create(uri + "/player/" + user + "/" + path), "application/json", 404, 410).map(body -> json(text(body)));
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

}
