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
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/// The games of Lichess, read from a stub of its export of the games of a user, which has the players `Magnus_Fan`, of
/// a few games, and `busy`, of a full page of them, and limits the requests of the player `limited`
public class LichessTest {

  private static final List<String> requests = new CopyOnWriteArrayList<>();
  private static final List<String> userAgents = new CopyOnWriteArrayList<>();
  private static HttpServer stub;
  private static Lichess lichess;

  @BeforeAll
  public static void setUp() throws IOException {
    stub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    stub.createContext("/api/games/user/", LichessTest::export);
    stub.start();
    lichess = new Lichess(URI.create("http://localhost:" + stub.getAddress().getPort() + "/"));
  }

  @AfterAll
  public static void tearDown() {
    stub.stop(0);
  }

  private static void export(HttpExchange exchange) throws IOException {
    requests.add(exchange.getRequestURI().toString());
    userAgents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
    switch (exchange.getRequestURI().getPath()) {
      case "/api/games/user/magnus_fan" -> respond(exchange, 200, """
          {"id": "win00001", "rated": true, "variant": "standard", "speed": "blitz", "createdAt": 1798000000000, "lastMoveAt": 1798000300000, \
          "status": "resign", "winner": "white", "opening": {"eco": "B20", "name": "Sicilian Defense"}, "clock": {"initial": 180, "increment": 2}, \
          "players": {"white": {"user": {"name": "Magnus_Fan", "id": "magnus_fan"}, "rating": 1500}, "black": {"user": {"name": "Opponent", "id": "opponent"}, "rating": 1480}}, \
          "pgn": "[White \\"Magnus_Fan\\"]\\n\\n1. e4 c5 1-0"}
          {"id": "drw00002", "rated": false, "variant": "standard", "speed": "correspondence", "createdAt": 1797000000000, "lastMoveAt": 1797500000000, \
          "status": "stalemate", "daysPerTurn": 3, \
          "players": {"white": {"aiLevel": 5}, "black": {"user": {"name": "Magnus_Fan", "id": "magnus_fan"}, "rating": 1510}}, \
          "pgn": "[White \\"lichess AI level 5\\"]\\n\\n1. e4 e5 1/2-1/2"}
          {"id": "c960xxx3", "variant": "chess960", "speed": "blitz", "createdAt": 1796000000000, "status": "mate", "winner": "black", \
          "players": {"white": {"user": {"name": "Magnus_Fan", "id": "magnus_fan"}}, "black": {"user": {"name": "Third", "id": "third"}}}, "pgn": "1. e4 *"}
          {"id": "abrt0004", "variant": "standard", "speed": "bullet", "createdAt": 1795000000000, "status": "aborted", \
          "players": {"white": {"user": {"name": "Magnus_Fan", "id": "magnus_fan"}}, "black": {"user": {"name": "Fourth", "id": "fourth"}}}, "pgn": "*"}
          """);
      case "/api/games/user/busy" -> respond(exchange, 200, IntStream.range(0, Lichess.PageSize)
          .mapToObj(i -> """
              {"id": "g%07d", "variant": "standard", "speed": "bullet", "createdAt": %d, "status": "outoftime", "winner": "black", \
              "players": {"white": {"user": {"name": "Busy", "id": "busy"}}, "black": {"user": {"name": "X", "id": "x"}}}, "pgn": "1. e4 0-1"}"""
              .formatted(i, 1798000000000L - i * 1000L))
          .collect(Collectors.joining("\n", "", "\n")));
      case "/api/games/user/limited" -> respond(exchange, 429, "{\"error\": \"Too many requests\"}");
      case "/api/games/user/broken" -> respond(exchange, 200, "<html>Down for maintenance</html>\n");
      default -> respond(exchange, 404, "{\"error\": \"Not found\"}");
    }
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/x-ndjson");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  @Test
  public void theGamesAreTheLatestFirstWithoutVariantsOrAbortedGames() {
    HttpResponse<byte[]> response = get("/lichess/Magnus_Fan/games");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode page = json(response), games = page.path("games");
    assertThat(games.size()).isEqualTo(2);
    // A page of fewer games than asked for is the last
    assertThat(page.has("until")).isFalse();
    JsonNode win = games.path(0), draw = games.path(1);
    assertThat(win.path("url").asString()).isEqualTo("https://lichess.org/win00001");
    assertThat(win.path("endTime").asLong()).isEqualTo(1798000300L);
    assertThat(win.path("timeClass").asString()).isEqualTo("blitz");
    assertThat(win.path("timeControl").asString()).isEqualTo("180+2");
    assertThat(win.path("rated").asBoolean()).isTrue();
    assertThat(win.path("color").asString()).isEqualTo("white");
    assertThat(win.path("white").path("rating").asInt()).isEqualTo(1500);
    assertThat(win.path("white").path("result").asString()).isEqualTo("win");
    assertThat(win.path("black").path("username").asString()).isEqualTo("Opponent");
    assertThat(win.path("black").path("result").asString()).isEqualTo("resigned");
    assertThat(win.path("opening").asString()).isEqualTo("Sicilian Defense");
    assertThat(win.path("pgn").asString()).isEqualTo("[White \"Magnus_Fan\"]\n\n1. e4 c5 1-0");
    assertThat(draw.path("color").asString()).isEqualTo("black");
    assertThat(draw.path("timeClass").asString()).isEqualTo("daily");
    assertThat(draw.path("timeControl").asString()).isEqualTo("1/259200");
    assertThat(draw.path("white").path("username").asString()).isEqualTo("Stockfish level 5");
    assertThat(draw.path("white").path("result").asString()).isEqualTo("stalemate");
    assertThat(draw.path("black").path("result").asString()).isEqualTo("stalemate");
    assertThat(draw.path("opening").asString("")).isEmpty();
    // Lichess asks its clients to say who they are, and leaves out the variants itself
    assertThat(userAgents).isNotEmpty().containsOnly(GameSite.UserAgent);
    assertThat(requests).anyMatch(r -> r.startsWith("/api/games/user/magnus_fan?max=" + Lichess.PageSize + "&perfType=") && r.contains("pgnInJson=true"));
  }

  @Test
  public void aFullPageHasTheTimeOfTheOlderGames() {
    JsonNode page = json(get("/lichess/busy/games"));
    assertThat(page.path("games").size()).isEqualTo(Lichess.PageSize);
    long earliest = 1798000000000L - (Lichess.PageSize - 1) * 1000L;
    assertThat(page.path("until").asLong()).isEqualTo(earliest);
    assertThat(get("/lichess/busy/games?until=" + earliest).statusCode()).isEqualTo(200);
    assertThat(requests).anyMatch(r -> r.startsWith("/api/games/user/busy?") && r.endsWith("&until=" + earliest));
  }

  @Test
  public void anUntilThatIsNotATimeIsLeftOut() {
    requests.clear();
    assertThat(get("/lichess/busy/games?until=x%26max=1000").statusCode()).isEqualTo(200);
    assertThat(requests).singleElement().matches(r -> !r.contains("until") && !r.contains("max=1000"));
  }

  @Test
  public void theResultsAreNamedAsChessComNamesThem() {
    assertThat(Lichess.result("white", "white", "mate")).isEqualTo("win");
    assertThat(Lichess.result("black", "white", "mate")).isEqualTo("checkmated");
    assertThat(Lichess.result("black", "white", "outoftime")).isEqualTo("timeout");
    assertThat(Lichess.result("black", "white", "timeout")).isEqualTo("abandoned");
    assertThat(Lichess.result("black", "white", "cheat")).isEqualTo("lose");
    assertThat(Lichess.result("white", null, "draw")).isEqualTo("agreed");
    assertThat(Lichess.result("white", null, "outoftime")).isEqualTo("timevsinsufficient");
    assertThat(Lichess.result("white", null, "insufficientMaterialClaim")).isEqualTo("insufficient");
    assertThat(Lichess.timeClass("ultraBullet")).isEqualTo("bullet");
    assertThat(Lichess.timeClass("classical")).isEqualTo("classical");
  }

  @Test
  public void aUserWhoIsNotAPlayerIsNotFound() {
    HttpResponse<byte[]> response = get("/lichess/nobody/games");
    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(json(response).path("error").asString()).isEqualTo("There is no player nobody on Lichess");
  }

  @Test
  public void aNameThatCantBeAPlayersIsABadRequest() {
    assertThat(get("/lichess/a%20b/games").statusCode()).isEqualTo(400);
    assertThat(get("/lichess/..%2Fx/games").statusCode()).isEqualTo(400);
    assertThat(get("/lichess/x/games").statusCode()).isEqualTo(400);
  }

  @Test
  public void lichessLimitingTheRequestsIsABadGateway() {
    HttpResponse<byte[]> response = get("/lichess/limited/games");
    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(json(response).path("error").asString()).isEqualTo("Lichess is busy: try again in a minute");
  }

  @Test
  public void anAnswerThatIsNotJsonIsABadGateway() {
    HttpResponse<byte[]> response = get("/lichess/broken/games");
    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(json(response).path("error").asString()).isEqualTo("Lichess answered with no JSON");
  }

  @Test
  public void otherRequestsAreNotOfLichess() {
    assertThat(lichess.respond(request("/games"))).isNull();
    assertThat(lichess.respond(request("/chess.com/magnus_fan/games"))).isNull();
    assertThat(lichess.respond(new HttpRequest<>(Method.POST, URI.create("http://localhost/lichess/magnus_fan/games"), Headers.of(), null))).isNull();
  }

  private static HttpResponse<byte[]> get(String path) {
    return lichess.respond(request(path)).block(Duration.ofSeconds(20));
  }

  private static HttpRequest<byte[]> request(String path) {
    return new HttpRequest<>(Method.GET, URI.create("http://localhost" + path), Headers.of(), null);
  }

  private static JsonNode json(HttpResponse<byte[]> response) {
    return DataType.objectMapper.readTree(new String(response.body(), UTF_8));
  }

}
