package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/// The games of Lichess searched by their moves, from a stub of the opening explorer and of the export of a game. The
/// stub answers the position after 1. e4 e5 of both databases, finds the move e2e5 illegal, refuses a wrong token, and
/// limits the requests of the position after 1. d4.
public class LichessExplorerTest {

  private static final List<String> requests = new CopyOnWriteArrayList<>();
  private static final List<String> authorizations = new CopyOnWriteArrayList<>();
  private static HttpServer stub;
  private static URI explorerUri, lichessUri;
  private static LichessExplorer explorer;

  @BeforeAll
  public static void setUp() throws IOException {
    stub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    stub.createContext("/explorer/", LichessExplorerTest::explorer);
    stub.createContext("/lichess/game/export/", LichessExplorerTest::export);
    stub.start();
    String base = "http://localhost:" + stub.getAddress().getPort();
    explorerUri = URI.create(base + "/explorer/");
    lichessUri = URI.create(base + "/lichess");
    explorer = new LichessExplorer(explorerUri, lichessUri, "the-token");
  }

  @AfterAll
  public static void tearDown() {
    stub.stop(0);
  }

  @BeforeEach
  public void clear() {
    requests.clear();
    authorizations.clear();
  }

  private static void explorer(HttpExchange exchange) throws IOException {
    requests.add(exchange.getRequestURI().toString());
    authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
    if (!"Bearer the-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
      respond(exchange, 401, "text/html", "<html>401 Authorization Required</html>");
      return;
    }
    String path = exchange.getRequestURI().getPath(), query = exchange.getRequestURI().getRawQuery();
    String play = query != null && query.contains("play=") ? query.replaceAll(".*play=([^&]*).*", "$1") : "";
    if (path.equals("/explorer/masters/pgn/mast0001")) {
      respond(exchange, 200, "application/x-chess-pgn", "[Event \"Candidates\"]\n\n1. e4 e5 2. Nf3 1-0\n");
      return;
    }
    if (path.startsWith("/explorer/masters/pgn/")) {
      respond(exchange, 404, "text/plain", "not found");
      return;
    }
    if (play.contains("e2e5")) {
      respond(exchange, 400, "text/plain", "bad request: illegal move e2e5: illegal uci move");
      return;
    }
    if (play.equals("d2d4")) {
      respond(exchange, 429, "text/plain", "too many requests");
      return;
    }
    if (play.equals("g1f3")) {
      respond(exchange, 200, "application/json", "<html>Down for maintenance</html>");
      return;
    }
    switch (path) {
      case "/explorer/lichess" -> respond(exchange, 200, "application/json", """
          {"opening": {"eco": "C20", "name": "King's Pawn Game"}, "white": 600, "draws": 100, "black": 300,
           "moves": [
             {"uci": "g1f3", "san": "Nf3", "averageRating": 1700, "white": 500, "draws": 80, "black": 220, "game": null, "opening": null},
             {"uci": "f1c4", "san": "Bc4", "averageRating": 1650, "white": 100, "draws": 20, "black": 80, "game": null, "opening": null}
           ],
           "topGames": [
             {"uci": "g1f3", "id": "top00001", "url": "/game/top00001", "winner": "white", "speed": "blitz", "mode": "rated",
              "white": {"name": "Top", "title": "GM", "rating": 2900}, "black": {"name": "Other", "rating": 2850}, "year": 2026, "month": "2026-11"}
           ],
           "recentGames": [
             {"uci": "f1c4", "id": "rec00002", "url": "/game/rec00002", "winner": null, "speed": "ultraBullet", "mode": "casual",
              "white": {"name": "Fast", "rating": 1500}, "black": {"name": "Faster", "rating": 1510}, "year": 2026, "month": "2026-12"},
             {"uci": "g1f3", "id": "top00001", "url": "/game/top00001", "winner": "white", "speed": "blitz", "mode": "rated",
              "white": {"name": "Top", "title": "GM", "rating": 2900}, "black": {"name": "Other", "rating": 2850}, "year": 2026, "month": "2026-11"}
           ]}
          """);
      case "/explorer/masters" -> respond(exchange, 200, "application/json", """
          {"opening": null, "white": 10, "draws": 20, "black": 5, "moves": [],
           "topGames": [
             {"uci": "g1f3", "id": "mast0001", "winner": "black", "white": {"name": "Carlsen, M.", "rating": 2830},
              "black": {"name": "Caruana, F.", "rating": 2800}, "year": 2024, "month": null, "event": "Candidates"}
           ]}
          """);
      default -> respond(exchange, 404, "text/plain", "not found");
    }
  }

  private static void export(HttpExchange exchange) throws IOException {
    requests.add(exchange.getRequestURI().toString());
    if (exchange.getRequestURI().getPath().equals("/lichess/game/export/top00001"))
      respond(exchange, 200, "application/x-chess-pgn", "[White \"Top\"]\n\n1. e4 e5 2. Nf3 1-0\n");
    else
      respond(exchange, 404, "text/plain", "not found");
  }

  private static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", contentType);
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  @Test
  public void theGamesOfLichessAreTheTopGamesFirstEachOnce() {
    HttpResponse<byte[]> response = get("/lichess/explorer/lichess?play=e2e4,e7e5");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode position = json(response);
    assertThat(position.path("opening").path("eco").asString()).isEqualTo("C20");
    assertThat(position.path("opening").path("name").asString()).isEqualTo("King's Pawn Game");
    assertThat(position.path("white").asLong()).isEqualTo(600);
    assertThat(position.path("draws").asLong()).isEqualTo(100);
    assertThat(position.path("black").asLong()).isEqualTo(300);
    JsonNode next = position.path("moves").path(0);
    assertThat(next.path("uci").asString()).isEqualTo("g1f3");
    assertThat(next.path("san").asString()).isEqualTo("Nf3");
    assertThat(next.path("white").asLong()).isEqualTo(500);
    assertThat(next.path("averageRating").asInt()).isEqualTo(1700);
    JsonNode games = position.path("games");
    assertThat(games.size()).isEqualTo(2);
    JsonNode top = games.path(0), recent = games.path(1);
    assertThat(top.path("id").asString()).isEqualTo("top00001");
    assertThat(top.path("url").asString()).isEqualTo("https://lichess.org/top00001");
    assertThat(top.path("top").asBoolean()).isTrue();
    assertThat(top.path("white").path("username").asString()).isEqualTo("Top");
    assertThat(top.path("white").path("title").asString()).isEqualTo("GM");
    assertThat(top.path("white").path("rating").asInt()).isEqualTo(2900);
    assertThat(top.path("result").asString()).isEqualTo("1-0");
    assertThat(top.path("date").asString()).isEqualTo("2026-11");
    assertThat(top.path("timeClass").asString()).isEqualTo("blitz");
    assertThat(top.path("rated").asBoolean()).isTrue();
    assertThat(recent.path("top").asBoolean()).isFalse();
    assertThat(recent.path("result").asString()).isEqualTo("1/2-1/2");
    assertThat(recent.path("timeClass").asString()).isEqualTo("bullet");
    assertThat(recent.path("rated").asBoolean()).isFalse();
    // The explorer is asked for standard chess with the token, by the moves as they are
    assertThat(requests).singleElement().matches(r -> r.startsWith("/explorer/lichess?variant=standard&") && r.endsWith("&play=e2e4,e7e5"));
    assertThat(authorizations).containsOnly("Bearer the-token");
  }

  @Test
  public void theGamesOfTheMastersAreOfTheirEventAndYear() {
    JsonNode position = json(get("/lichess/explorer/masters?play=e2e4,e7e5"));
    assertThat(position.path("opening").path("name").asString(null)).isNull();
    JsonNode game = position.path("games").path(0);
    assertThat(game.path("url").asString()).isEqualTo("https://lichess.org/import/master/mast0001/white");
    assertThat(game.path("result").asString()).isEqualTo("0-1");
    assertThat(game.path("date").asString()).isEqualTo("2024");
    assertThat(game.path("event").asString()).isEqualTo("Candidates");
    assertThat(game.path("timeClass").asString(null)).isNull();
    assertThat(requests).singleElement().matches(r -> r.startsWith("/explorer/masters?") && r.endsWith("&play=e2e4,e7e5"));
  }

  @Test
  public void withoutMovesTheStartingPositionIsSearched() {
    assertThat(get("/lichess/explorer/masters").statusCode()).isEqualTo(200);
    assertThat(get("/lichess/explorer/masters?play=").statusCode()).isEqualTo(200);
    assertThat(requests).hasSize(2).allMatch(r -> r.endsWith("&play="));
  }

  @Test
  public void movesThatAreNotUciAreABadRequestNotAsked() {
    for (String moves : List.of("e4,e5", "e2e4,,e7e5", "e2e4%26recentGames=8", "e7e8k", "i2i4")) {
      HttpResponse<byte[]> response = get("/lichess/explorer/lichess?play=" + moves);
      assertThat(response.statusCode()).as(moves).isEqualTo(400);
      assertThat(json(response).path("error").asString()).startsWith("Not a move in UCI: ");
    }
    String tooMany = IntStream.range(0, LichessExplorer.MaxMoves + 1).mapToObj(_ -> "g1f3").collect(Collectors.joining(","));
    assertThat(get("/lichess/explorer/lichess?play=" + tooMany).statusCode()).isEqualTo(400);
    assertThat(requests).isEmpty();
  }

  @Test
  public void anIllegalMoveIsABadRequestWithTheExplorersError() {
    HttpResponse<byte[]> response = get("/lichess/explorer/lichess?play=e2e5");
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(json(response).path("error").asString()).isEqualTo("The moves can't be played: bad request: illegal move e2e5: illegal uci move");
  }

  @Test
  public void aWrongTokenIsABadGateway() {
    var wrong = new LichessExplorer(explorerUri, lichessUri, "wrong");
    HttpResponse<byte[]> response = wrong.respond(request("/lichess/explorer/lichess?play=e2e4")).block(Duration.ofSeconds(20));
    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(json(response).path("error").asString()).isEqualTo("Lichess refused the token of this server");
  }

  @Test
  public void lichessLimitingTheRequestsIsABadGateway() {
    HttpResponse<byte[]> response = get("/lichess/explorer/lichess?play=d2d4");
    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(json(response).path("error").asString()).isEqualTo("Lichess is busy: try again in a minute");
  }

  @Test
  public void anAnswerThatIsNotJsonIsABadGateway() {
    HttpResponse<byte[]> response = get("/lichess/explorer/lichess?play=g1f3");
    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(json(response).path("error").asString()).isEqualTo("Lichess answered with no JSON");
  }

  @Test
  public void withoutATokenTheExplorerIsUnavailable() {
    var unconfigured = new LichessExplorer(explorerUri, lichessUri, null);
    for (String path : List.of("/lichess/explorer/lichess?play=e2e4", "/lichess/explorer/masters/mast0001/pgn")) {
      HttpResponse<byte[]> response = unconfigured.respond(request(path)).block(Duration.ofSeconds(20));
      assertThat(response.statusCode()).isEqualTo(503);
      assertThat(json(response).path("error").asString()).isEqualTo("The opening explorer of Lichess isn't configured on this server");
    }
    assertThat(requests).isEmpty();
  }

  @Test
  public void thePgnOfAGameOfLichessIsExportedFromLichess() {
    HttpResponse<byte[]> response = get("/lichess/explorer/lichess/top00001/pgn");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json(response).path("pgn").asString()).isEqualTo("[White \"Top\"]\n\n1. e4 e5 2. Nf3 1-0\n");
    assertThat(requests).singleElement().matches(r -> r.startsWith("/lichess/game/export/top00001?"));
  }

  @Test
  public void thePgnOfAGameOfTheMastersIsFromTheExplorer() {
    HttpResponse<byte[]> response = get("/lichess/explorer/masters/mast0001/pgn");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json(response).path("pgn").asString()).startsWith("[Event \"Candidates\"]");
    assertThat(authorizations).containsOnly("Bearer the-token");
  }

  @Test
  public void aGameLichessDoesntHaveIsNotFound() {
    for (String path : List.of("/lichess/explorer/lichess/nogame01/pgn", "/lichess/explorer/masters/nogame01/pgn")) {
      HttpResponse<byte[]> response = get(path);
      assertThat(response.statusCode()).as(path).isEqualTo(404);
      assertThat(json(response).path("error").asString()).isEqualTo("There is no game nogame01 on Lichess");
    }
  }

  @Test
  public void otherRequestsAreNotOfTheExplorer() {
    assertThat(explorer.respond(request("/games"))).isNull();
    assertThat(explorer.respond(request("/lichess/magnus_fan/games"))).isNull();
    assertThat(explorer.respond(request("/lichess/explorer/player?play=e2e4"))).isNull();
    assertThat(explorer.respond(request("/lichess/explorer/lichess/a%2Fb/pgn"))).isNull();
    assertThat(explorer.respond(new HttpRequest<>(Method.POST, URI.create("http://localhost/lichess/explorer/lichess"), Headers.of(), null))).isNull();
  }

  private static HttpResponse<byte[]> get(String path) {
    return explorer.respond(request(path)).block(Duration.ofSeconds(20));
  }

  private static HttpRequest<byte[]> request(String path) {
    return new HttpRequest<>(Method.GET, URI.create("http://localhost" + path), Headers.of(), null);
  }

  private static JsonNode json(HttpResponse<byte[]> response) {
    return DataType.objectMapper.readTree(new String(response.body(), UTF_8));
  }

}
