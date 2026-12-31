package com.github.thxmasj.kibitzer.api;

import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/// The games that begin with the moves played on the page's board, found by the
/// [opening explorer](https://lichess.org/api#tag/Opening-Explorer) of Lichess, in one of its databases: the rated
/// games played on Lichess, `lichess`, or the games of masters over the board, `masters`. The explorer takes a token of
/// a Lichess account, which the API sends with every request, so the page needs none.
///
/// | Request                                    | Response                                                                 |
/// |--------------------------------------------|--------------------------------------------------------------------------|
/// | `GET /lichess/explorer/{db}?play={moves}`  | `200 OK` with the `opening`, the results, the next `moves` and the `games` |
/// | `GET /lichess/explorer/{db}/{id}/pgn`      | `200 OK` with the `pgn` of the game                                      |
///
/// The moves are in UCI, separated by commas, e.g. `e2e4,e7e5,g1f3`, as the explorer takes them, or none for the
/// starting position. Moves that aren't UCI, or that the explorer finds illegal, are answered with `400 Bad Request`,
/// a game it doesn't have with `404 Not Found`, no token configured with `503 Service Unavailable`, and Lichess failing
/// or refusing, the token included, with `502 Bad Gateway`, each with the `error`.
final class LichessExplorer extends GameSite {

  /// The most moves of a search, more than any opening has
  static final int MaxMoves = 60;

  private static final Pattern search = Pattern.compile("/lichess/explorer/(lichess|masters)");
  private static final Pattern pgn = Pattern.compile("/lichess/explorer/(lichess|masters)/([A-Za-z0-9]{8,12})/pgn");
  private static final Pattern play = Pattern.compile("(?:^|&)play=([^&]*)(?:&|$)");
  private static final Pattern uci = Pattern.compile("[a-h][1-8][a-h][1-8][qrbn]?");
  /// The explorer is asked for no player's games, so no name is one of its players
  private static final Pattern noUserName = Pattern.compile("(?!)");

  private final URI lichess;
  private final String token;

  /// @param explorer the base URI of the opening explorer, `https://explorer.lichess.org` unless configured otherwise
  /// @param lichess  the base URI of Lichess, which the PGN of a game of the database `lichess` is exported from
  /// @param token    the token of a Lichess account the explorer is asked with, or null if none is configured
  LichessExplorer(URI explorer, URI lichess, String token) {
    super("Lichess", noUserName, explorer);
    this.lichess = URI.create(lichess.toString().replaceAll("/+$", ""));
    this.token = token;
  }

  @Override
  Mono<HttpResponse<byte[]>> respond(com.github.thxmasj.backend.http.HttpRequest<byte[]> request) {
    if (request.method() != Method.GET)
      return null;
    String path = request.uri().getRawPath();
    Matcher s = search.matcher(path), p = pgn.matcher(path);
    if (!s.matches() && !p.matches())
      return null;
    if (token == null)
      return Mono.just(error(new Failure(503, "The opening explorer of Lichess isn't configured on this server")));
    if (p.matches())
      return answer(pgn(p.group(1), p.group(2)));
    String query = request.uri().getRawQuery();
    Matcher m = play.matcher(query != null ? query : "");
    List<String> moves = m.find() && !m.group(1).isEmpty() ? List.of(m.group(1).split(",", -1)) : List.of();
    if (moves.size() > MaxMoves)
      return Mono.just(error(new Failure(400, "At most " + MaxMoves + " moves can be searched")));
    for (String move : moves)
      if (!uci.matcher(move).matches())
        return Mono.just(error(new Failure(400, "Not a move in UCI: " + move)));
    return answer(search(s.group(1), String.join(",", moves)));
  }

  private Map<String, String> authorization() {
    return Map.of("Authorization", "Bearer " + token);
  }

  @Override
  Failure failure(int status) {
    return switch (status) {
      case 401, 403 -> new Failure(502, "Lichess refused the token of this server");
      case 429 -> new Failure(502, "Lichess is busy: try again in a minute");
      default -> super.failure(status);
    };
  }

  /// What the explorer has of the position after the moves
  private Mono<Map<String, Object>> search(String db, String moves) {
    String query = db.equals("masters")
        ? "/masters?moves=12&topGames=15&play=" + moves
        : "/lichess?variant=standard&moves=12&topGames=4&recentGames=4&play=" + moves;
    return get(URI.create(uri + query), "application/json", authorization()).map(response -> {
      if (response.statusCode() == 400)
        throw new Failure(400, "The moves can't be played: " + text(response.body()).strip());
      if (response.statusCode() != 200)
        throw failure(response.statusCode());
      return position(db, json(text(response.body())));
    });
  }

  /// The PGN of the game, exported from Lichess for a game played there, or from the explorer for one of the masters
  private Mono<Map<String, Object>> pgn(String db, String id) {
    URI source = db.equals("masters")
        ? URI.create(uri + "/masters/pgn/" + id)
        : URI.create(lichess + "/game/export/" + id + "?clocks=false&evals=false");
    return get(source, "application/x-chess-pgn", authorization()).map(response -> {
      if (response.statusCode() == 404)
        throw new Failure(404, "There is no game " + id + " on Lichess");
      if (response.statusCode() != 200)
        throw failure(response.statusCode());
      String text = text(response.body());
      if (text.isBlank())
        throw new Failure(404, "There is no game " + id + " on Lichess");
      return Map.of("pgn", text);
    });
  }

  /// The opening of the position, the results of the games reaching it, the moves played from it, and its games, the
  /// top games first, each once
  private static Map<String, Object> position(String db, JsonNode answer) {
    var result = new LinkedHashMap<String, Object>();
    JsonNode opening = answer.path("opening");
    result.put("opening", opening.isObject()
        ? Map.of("eco", opening.path("eco").asString(""), "name", opening.path("name").asString(""))
        : null);
    result.put("white", answer.path("white").asLong(0));
    result.put("draws", answer.path("draws").asLong(0));
    result.put("black", answer.path("black").asLong(0));
    var moves = new ArrayList<Map<String, Object>>();
    for (JsonNode move : answer.path("moves")) {
      var m = new LinkedHashMap<String, Object>();
      m.put("uci", move.path("uci").asString(""));
      m.put("san", move.path("san").asString(""));
      m.put("white", move.path("white").asLong(0));
      m.put("draws", move.path("draws").asLong(0));
      m.put("black", move.path("black").asLong(0));
      m.put("averageRating", move.path("averageRating").isNumber() ? move.path("averageRating").asInt() : null);
      moves.add(m);
    }
    result.put("moves", moves);
    var games = new ArrayList<Map<String, Object>>();
    Set<String> ids = new LinkedHashSet<>();
    for (String list : List.of("topGames", "recentGames"))
      for (JsonNode game : answer.path(list))
        if (ids.add(game.path("id").asString("")))
          games.add(game(db, game, list.equals("topGames")));
    result.put("games", games);
    return result;
  }

  private static Map<String, Object> game(String db, JsonNode game, boolean top) {
    String id = game.path("id").asString("");
    var g = new LinkedHashMap<String, Object>();
    g.put("id", id);
    g.put("url", db.equals("masters") ? "https://lichess.org/import/master/" + id + "/white" : "https://lichess.org/" + id);
    g.put("top", top);
    g.put("white", player(game.path("white")));
    g.put("black", player(game.path("black")));
    String winner = game.path("winner").asString(null);
    g.put("result", "white".equals(winner) ? "1-0" : "black".equals(winner) ? "0-1" : "1/2-1/2");
    // The month as yyyy-mm, or the year alone of a game of a master whose month isn't known
    g.put("date", game.path("month").isString() ? game.path("month").asString() : game.path("year").isNumber() ? String.valueOf(game.path("year").asInt()) : null);
    g.put("timeClass", Lichess.timeClass(game.path("speed").asString(null)));
    g.put("rated", game.has("mode") ? game.path("mode").asString("").equals("rated") : null);
    g.put("event", game.path("event").asString(null));
    return g;
  }

  private static Map<String, Object> player(JsonNode player) {
    var p = new LinkedHashMap<String, Object>();
    p.put("username", player.path("name").asString(null));
    p.put("title", player.path("title").asString(null));
    p.put("rating", player.path("rating").isNumber() ? player.path("rating").asInt() : null);
    return p;
  }

}
