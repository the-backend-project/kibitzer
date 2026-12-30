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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/// The games of chess.com, read from a stub of its published data, which has the player `Magnus_Fan` only, and refuses
/// the player `blocked`, as Cloudflare refuses a client it doesn't trust
public class ChessComTest {

  private static final List<String> userAgents = new CopyOnWriteArrayList<>();
  private static HttpServer stub;
  private static ChessCom chessCom;

  @BeforeAll
  public static void setUp() throws IOException {
    stub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    stub.createContext("/pub/player/", ChessComTest::publishedData);
    stub.start();
    chessCom = new ChessCom(URI.create("http://localhost:" + stub.getAddress().getPort() + "/pub/"));
  }

  @AfterAll
  public static void tearDown() {
    stub.stop(0);
  }

  private static void publishedData(HttpExchange exchange) throws IOException {
    userAgents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
    String base = "http://localhost:" + stub.getAddress().getPort() + "/pub/player/magnus_fan/games/";
    switch (exchange.getRequestURI().getPath()) {
      case "/pub/player/magnus_fan/games/archives" -> respond(exchange, 200, """
          {"archives": ["%s2026/11", "%s2026/12"]}
          """.formatted(base, base));
      case "/pub/player/magnus_fan/games/2026/12" -> respond(exchange, 200, """
          {"games": [
            {"url": "https://www.chess.com/game/live/1", "pgn": "[White \\"Magnus_Fan\\"]\\n\\n1. e4 c5 1-0", "time_control": "180",
             "end_time": 1798000000, "rated": true, "time_class": "blitz", "rules": "chess",
             "white": {"rating": 1500, "result": "win", "username": "Magnus_Fan"},
             "black": {"rating": 1480, "result": "resigned", "username": "Opponent"},
             "eco": "https://www.chess.com/openings/Sicilian-Defense"},
            {"url": "https://www.chess.com/game/live/2", "pgn": "[White \\"X\\"]\\n\\n1. e4 e5 1/2-1/2", "time_control": "600",
             "end_time": 1798500000, "rated": false, "time_class": "rapid", "rules": "chess",
             "white": {"rating": 1600, "result": "agreed", "username": "Other"},
             "black": {"rating": 1510, "result": "agreed", "username": "Magnus_Fan"}},
            {"url": "https://www.chess.com/game/live/3", "pgn": "[Variant \\"Chess960\\"]\\n\\n1. e4 *", "end_time": 1798600000,
             "time_class": "blitz", "rules": "chess960",
             "white": {"username": "Magnus_Fan"}, "black": {"username": "Third"}}
          ]}
          """);
      case "/pub/player/blocked/games/archives" -> respond(exchange, 403, "<html>Just a moment...</html>");
      default -> respond(exchange, 404, "{\"code\": 0, \"message\": \"User \\\"x\\\" not found.\"}");
    }
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  @Test
  public void theMonthsOfAPlayerAreTheLatestFirst() {
    HttpResponse<byte[]> response = get("/chess.com/Magnus_Fan/games");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json(response).path("months").toString()).isEqualTo("[\"2026/12\",\"2026/11\"]");
    // chess.com refuses a client that doesn't say who it is
    assertThat(userAgents).isNotEmpty().containsOnly(ChessCom.UserAgent);
  }

  @Test
  public void theGamesOfAMonthAreTheLatestFirstWithoutVariants() {
    JsonNode games = json(get("/chess.com/magnus_fan/games/2026/12")).path("games");
    assertThat(games.size()).isEqualTo(2);
    JsonNode draw = games.path(0), win = games.path(1);
    assertThat(draw.path("url").asString()).isEqualTo("https://www.chess.com/game/live/2");
    assertThat(draw.path("color").asString()).isEqualTo("black");
    assertThat(draw.path("rated").asBoolean()).isFalse();
    assertThat(draw.path("opening").asString("")).isEmpty();
    assertThat(win.path("color").asString()).isEqualTo("white");
    assertThat(win.path("timeClass").asString()).isEqualTo("blitz");
    assertThat(win.path("timeControl").asString()).isEqualTo("180");
    assertThat(win.path("endTime").asLong()).isEqualTo(1798000000L);
    assertThat(win.path("white").path("rating").asInt()).isEqualTo(1500);
    assertThat(win.path("black").path("username").asString()).isEqualTo("Opponent");
    assertThat(win.path("black").path("result").asString()).isEqualTo("resigned");
    assertThat(win.path("opening").asString()).isEqualTo("Sicilian Defense");
    assertThat(win.path("pgn").asString()).isEqualTo("[White \"Magnus_Fan\"]\n\n1. e4 c5 1-0");
  }

  @Test
  public void theOpeningIsNamedWithoutTheMovesThatFollowIt() {
    assertThat(ChessCom.opening("https://www.chess.com/openings/Modern-Defense-Three-Pawns-Attack-3...d6-4.Nc3"))
        .isEqualTo("Modern Defense Three Pawns Attack");
    assertThat(ChessCom.opening("https://www.chess.com/openings/Alapin-Sicilian-Defense...6.cxd4-b6")).isEqualTo("Alapin Sicilian Defense");
    assertThat(ChessCom.opening("https://www.chess.com/openings/Sicilian-Defense")).isEqualTo("Sicilian Defense");
    assertThat(ChessCom.opening("https://www.chess.com/openings/")).isNull();
    assertThat(ChessCom.opening("")).isNull();
  }

  @Test
  public void aUserWhoIsNotAPlayerIsNotFound() {
    HttpResponse<byte[]> response = get("/chess.com/nobody/games");
    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(json(response).path("error").asString()).isEqualTo("There is no player nobody on chess.com");
  }

  @Test
  public void aNameThatCantBeAPlayersIsABadRequest() {
    assertThat(get("/chess.com/a%20b/games").statusCode()).isEqualTo(400);
    assertThat(get("/chess.com/..%2Fx/games").statusCode()).isEqualTo(400);
  }

  @Test
  public void chessComRefusingIsABadGateway() {
    HttpResponse<byte[]> response = get("/chess.com/blocked/games");
    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(json(response).path("error").asString()).isEqualTo("chess.com answered 403");
  }

  @Test
  public void chessComUnreachableIsABadGateway() throws IOException {
    int port;
    try (var socket = new java.net.ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    var unreachable = new ChessCom(URI.create("http://localhost:" + port + "/pub"));
    HttpResponse<byte[]> response = unreachable.respond(request("/chess.com/magnus_fan/games")).block(Duration.ofSeconds(20));
    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(json(response).path("error").asString()).startsWith("chess.com can't be reached");
  }

  @Test
  public void otherRequestsAreNotOfChessCom() {
    assertThat(chessCom.respond(request("/games"))).isNull();
    assertThat(chessCom.respond(request("/chess.com/magnus_fan/games/2026"))).isNull();
    assertThat(chessCom.respond(new HttpRequest<>(Method.POST, URI.create("http://localhost/chess.com/magnus_fan/games"), Headers.of(), null))).isNull();
  }

  private static HttpResponse<byte[]> get(String path) {
    return chessCom.respond(request(path)).block(Duration.ofSeconds(20));
  }

  private static HttpRequest<byte[]> request(String path) {
    return new HttpRequest<>(Method.GET, URI.create("http://localhost" + path), Headers.of(), null);
  }

  private static JsonNode json(HttpResponse<byte[]> response) {
    return DataType.objectMapper.readTree(new String(response.body(), UTF_8));
  }

}
