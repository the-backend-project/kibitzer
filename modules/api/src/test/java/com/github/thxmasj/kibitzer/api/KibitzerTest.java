package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.thxmasj.kibitzer.Analysis.Classification;
import com.github.thxmasj.kibitzer.Analysis.Move;
import com.github.thxmasj.kibitzer.Analysis.Side;
import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.core.StateMachine;
import com.github.thxmasj.backend.core.database.DataSourceBuilder;
import com.github.thxmasj.backend.core.database.DatabaseWakeup;
import com.github.thxmasj.backend.database.mssql.MssqlDatabase;
import com.github.thxmasj.backend.http.inbox.HttpInbox;
import com.github.thxmasj.backend.http.inbox.HttpServer.Listening;
import com.github.thxmasj.kibitzer.Analysis;
import com.github.thxmasj.kibitzer.Pgn;
import com.github.thxmasj.kibitzer.Provider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/// Runs the API against the test database, the way it is deployed: migrate as admin, then serve as an ordinary
/// login, with stubs of the engine service, of a language model with the Chat Completions API, as run locally, and of
/// a provider a user chooses a model of with a key of their own
public class KibitzerTest {

  private static final String schema = UUID.randomUUID().toString();
  private static final String game = """
      [White "Scholar"]
      [Black "Victim"]

      1. e4 e5 2. Bc4 Nc6 3. Qh5 Nf6 4. Qxf7# 1-0
      """;
  private static final List<String> modelRequests = new CopyOnWriteArrayList<>();
  private static final List<String> modelAuthorizations = new CopyOnWriteArrayList<>();
  private static final List<String> engineAuthorizations = new CopyOnWriteArrayList<>();
  private static final List<String> providerRequests = new CopyOnWriteArrayList<>();
  private static final List<String> providerAuthorizations = new CopyOnWriteArrayList<>();
  private static HttpServer stubs;
  private static StateMachine stateMachine;
  private static Listening server;
  private static Config config;

  @BeforeAll
  public static void setUp() throws IOException {
    stubs = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    stubs.createContext("/engine/analyses", KibitzerTest::engine);
    stubs.createContext("/model/chat/completions", KibitzerTest::model);
    stubs.createContext("/provider/chat/completions", KibitzerTest::provider);
    stubs.createContext("/chess.com/player/", exchange -> respond(exchange, 200, "{\"archives\": [\"https://api.chess.com/pub/player/fan/games/2026/12\"]}"));
    stubs.createContext("/lichess/api/games/user/", exchange -> respond(exchange, 200, """
        {"id": "abcd1234", "variant": "standard", "speed": "blitz", "status": "mate", "winner": "white", "createdAt": 1798000000000, \
        "players": {"white": {"user": {"name": "Fan", "id": "fan"}}, "black": {"aiLevel": 3}}, "pgn": "1. e4 e5 1-0"}
        """));
    stubs.createContext("/explorer/lichess", exchange -> respond(exchange, 200, """
        {"opening": {"eco": "C20", "name": "King's Pawn Game"}, "white": 6, "draws": 1, "black": 3, \
        "moves": [{"uci": "g1f3", "san": "Nf3", "averageRating": 1700, "white": 5, "draws": 1, "black": 2, "game": null, "opening": null}], \
        "topGames": [{"uci": "g1f3", "id": "top00001", "winner": "white", "speed": "blitz", "mode": "rated", \
        "white": {"name": "Top", "rating": 2900}, "black": {"name": "Other", "rating": 2850}, "year": 2026, "month": "2026-11"}], \
        "recentGames": []}
        """));
    stubs.start();
    Kibitzer.migrate(config("testadmin", "Please_hide_me_too!", 11433));
    config = config("testlogin", "Please_hide_me!", 11433);
    Sealer sealer = Kibitzer.sealer(config);
    var games = Kibitzer.games(config, sealer);
    Page page = new Page(config.model(), games.providers());
    DatabaseWakeup wakeup = Kibitzer.wakeup(config);
    HttpInbox inbox = Kibitzer.inbox(games, sealer, page, wakeup);
    stateMachine = Kibitzer.stateMachine(config, inbox, wakeup);
    wakeup.await(Duration.ofSeconds(30));
    server = Kibitzer.serve(stateMachine, inbox, page, Kibitzer.sites(config), wakeup::isAwake, config.port());
  }

  @AfterAll
  public static void tearDown() throws Exception {
    if (server != null)
      server.close();
    if (stateMachine != null)
      stateMachine.close();
    stubs.stop(0);
  }

  private static Config config(String user, String password, int databasePort) {
    var env = new HashMap<String, String>();
    env.putAll(Map.of(
        "PORT", "0",
        "DATABASE_HOST", "localhost",
        "DATABASE_PORT", String.valueOf(databasePort),
        "DATABASE_NAME", "work",
        "DATABASE_USER", user,
        "DATABASE_PASSWORD", password,
        "DATABASE_TRUST_SERVER_CERTIFICATE", "true",
        "DATABASE_SCHEMA", schema,
        "DATABASE_ROLE", "Test"
    ));
    String stubUri = "http://localhost:" + stubs.getAddress().getPort();
    env.putAll(Map.of(
        "ENGINE_URL", stubUri + "/engine",
        "ENGINE_KEY", "engine-key",
        "LLM_API", "openai",
        "LLM_URL", stubUri + "/model",
        "LLM_MODEL", "local-model",
        "LLM_API_KEY", "local-key",
        "SUMMARY_LANGUAGE", "Norwegian"
    ));
    Config c = Config.fromEnvironment(env);
    // Gemini, as a user may choose it, at the stub
    return new Config(c.port(), c.database(), c.schema(), c.role(), c.engine(), c.engineKey(), c.analysisTimeout(), c.model(),
        Map.of(Provider.Gemini, URI.create(stubUri + "/provider")), c.language(), c.maxTokens(), c.summaryTimeout(), c.credentialsKey(),
        URI.create(stubUri + "/chess.com"), URI.create(stubUri + "/lichess"), URI.create(stubUri + "/explorer"), "lichess-token");
  }

  /// The engine service, which refuses a game with the illegal move Ke3, and analyses any other as the scholar's mate
  private static void engine(HttpExchange exchange) throws IOException {
    engineAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
    String pgn = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
    Analysis analysis = pgn.contains("Ke3") ? Analysis.refused("Illegal move Ke3") : new Analysis(
        "Stockfish 19",
        18,
        Pgn.read(pgn).tags(),
        "1-0",
        List.of(
            new Move(5, 3, true, "Qh5", "Nf3", "-0.33", 60, 3.1, Classification.Good,
                "d1h5", "g1f3", "r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3"),
            new Move(6, 3, false, "Nf6", "g6", "#1", 1300, 50, Classification.Blunder,
                "g8f6", "g7g6", "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4")
        ),
        new Side(90, 30, 0, 0, 0, 0, 0),
        new Side(40, 200, 0, 0, 1, 0, 0),
        "[White \"Scholar\"]\n\n3. Qh5 Nf6?? 4. Qxf7# 1-0\n",
        null
    );
    respond(exchange, analysis.error() != null ? 422 : 200, DataType.objectMapper.writeValueAsString(analysis));
  }

  /// A local language model, which reasons before it answers
  private static void model(HttpExchange exchange) throws IOException {
    modelRequests.add(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
    modelAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
    respond(exchange, 200, """
        {"model": "local-model", "choices": [{"message": {"role": "assistant",
        "content": "<think>Hmm.</think>\\n**Oversikt**: Svart overså matt."}, "finish_reason": "stop"}]}
        """);
  }

  /// A provider online, with the Chat Completions API, which a user chooses a model of
  private static void provider(HttpExchange exchange) throws IOException {
    providerRequests.add(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
    providerAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
    boolean sealed = exchange.getRequestHeaders().containsKey("Kibitzer-Credentials");
    respond(exchange, 200, """
        {"model": "gemini-test", "choices": [{"message": {"role": "assistant",
        "content": "%s"}, "finish_reason": "stop"}]}
        """.formatted(sealed ? "Sealed credentials were sent" : "A summary by Gemini"));
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  @Test
  public void whenAGameIsPostedThenItIsAnalysedAndSummedUp() throws Exception {
    HttpResponse<String> response = post("/games", game);
    assertThat(response.statusCode()).isEqualTo(202);
    String location = response.headers().firstValue("Location").orElseThrow();
    JsonNode accepted = DataType.objectMapper.readTree(response.body());
    assertThat(location).isEqualTo("/games/" + accepted.path("id").asString());
    assertThat(accepted.path("status").asString()).isEqualTo("Analysing");

    JsonNode report = await(location, "Summarised");
    assertThat(report.path("engine").asString()).isEqualTo("Stockfish 19");
    // The key of the engine service is added by the client, to every game
    assertThat(engineAuthorizations).isNotEmpty().containsOnly("Bearer engine-key");
    assertThat(report.path("tags").path("White").asString()).isEqualTo("Scholar");
    assertThat(report.path("black").path("blunders").asInt()).isEqualTo(1);
    assertThat(report.path("moves").path(1).path("classification").asString()).isEqualTo("Blunder");
    assertThat(report.path("moves").path(1).path("bestUci").asString()).isEqualTo("g7g6");
    assertThat(report.path("moves").path(1).path("fen").asString()).startsWith("r1bqkb1r/pppp1ppp/2n2n2/4p2Q/");
    assertThat(report.path("summary").asString()).isEqualTo("**Oversikt**: Svart overså matt.");
    assertThat(report.path("summaryModel").asString()).isEqualTo("local-model");
    // It chose no language, so it is written in the one configured
    assertThat(report.path("language").isString()).isFalse();

    // The model is asked in the language configured, with the analysis, and its key is added by the client
    String request = modelRequests.stream().filter(r -> r.contains("Scholar")).findFirst().orElseThrow();
    assertThat(request).contains("\"model\":\"local-model\"").contains("in Norwegian").contains("3... Nf6: blunder, g6 was best");
    assertThat(modelAuthorizations).contains("Bearer local-key");

    HttpResponse<String> pgn = get(location + "/pgn");
    assertThat(pgn.statusCode()).isEqualTo(200);
    assertThat(pgn.headers().firstValue("Content-Type")).hasValue("application/x-chess-pgn;charset=UTF-8");
    assertThat(pgn.body()).contains("Nf6??");
  }

  @Test
  public void whenAGameChoosesAModelOfAProviderThenItIsSummedUpWithTheUsersKey() throws Exception {
    HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/games"))
        .header("Content-Type", "application/x-chess-pgn")
        .header("LLM-Provider", "gemini")
        .header("LLM-Model", "gemini-test")
        .header("LLM-API-Key", "the-users-key")
        .POST(BodyPublishers.ofString(game.replace("Victim", "Gemini user")))
        .build());
    assertThat(response.statusCode()).isEqualTo(202);
    JsonNode report = await(response.headers().firstValue("Location").orElseThrow(), "Summarised");
    assertThat(report.path("summary").asString()).isEqualTo("A summary by Gemini");
    assertThat(report.path("summaryModel").asString()).isEqualTo("gemini-test");
    assertThat(report.toString()).doesNotContain("the-users-key");

    // The user's key is sent to the provider only, instead of the key configured
    String request = providerRequests.stream().filter(r -> r.contains("Gemini user")).findFirst().orElseThrow();
    assertThat(request).contains("\"model\":\"gemini-test\"").contains("in Norwegian").doesNotContain("the-users-key");
    assertThat(providerAuthorizations).containsOnly("Bearer the-users-key");
    assertThat(modelAuthorizations).doesNotContain("Bearer the-users-key");
    assertThat(modelRequests).noneMatch(r -> r.contains("Gemini user"));

    // The key is masked in the request stored, and sealed in the game and the request of the summary
    String stored = storedData();
    assertThat(stored).contains("LLM-API-Key").contains("gemini-test").doesNotContain("the-users-key");
  }

  @Test
  public void whenAGameChoosesALanguageThenItIsSummedUpInIt() throws Exception {
    HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/games"))
        .header("Content-Type", "application/x-chess-pgn")
        .header("Summary-Language", "pl")
        .POST(BodyPublishers.ofString(game.replace("Victim", "Polish reader")))
        .build());
    assertThat(response.statusCode()).isEqualTo(202);
    JsonNode report = await(response.headers().firstValue("Location").orElseThrow(), "Summarised");
    assertThat(report.path("language").asString()).isEqualTo("pl");

    // The model configured is asked in the language chosen, headings included, instead of the one configured
    String request = modelRequests.stream().filter(r -> r.contains("Polish reader")).findFirst().orElseThrow();
    assertThat(request).contains("in Polish", "Przegląd").doesNotContain("in Norwegian", "Oversikt");
  }

  @Test
  public void whenAGameChoosesAModelOfAProviderAndALanguageThenTheModelIsAskedInIt() throws Exception {
    HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/games"))
        .header("Content-Type", "application/x-chess-pgn")
        .header("Summary-Language", "en")
        .header("LLM-Provider", "gemini")
        .header("LLM-Model", "gemini-test")
        .header("LLM-API-Key", "the-users-key")
        .POST(BodyPublishers.ofString(game.replace("Victim", "English reader")))
        .build());
    assertThat(response.statusCode()).isEqualTo(202);
    JsonNode report = await(response.headers().firstValue("Location").orElseThrow(), "Summarised");
    assertThat(report.path("language").asString()).isEqualTo("en");

    // The user's model is asked in the language chosen, headings included, instead of the one configured
    String request = providerRequests.stream().filter(r -> r.contains("English reader")).findFirst().orElseThrow();
    assertThat(request).contains("\"model\":\"gemini-test\"", "in English", "What went well").doesNotContain("in Norwegian", "Oversikt");
  }

  @Test
  public void whenAGameChoosesALanguageNotOfferedThenBadRequest() throws Exception {
    HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/games"))
        .header("Summary-Language", "sv")
        .POST(BodyPublishers.ofString(game))
        .build());
    assertThat(response.statusCode()).isEqualTo(400);
  }

  /// All the data of the events and triggers stored, as text
  private static String storedData() throws Exception {
    var data = new StringBuilder();
    var dataSource = new DataSourceBuilder(new MssqlDatabase(), config.database()).build();
    try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
      for (String table : List.of("Event", "DelayedTrigger")) {
        try (var rows = statement.executeQuery("SELECT Data FROM [" + schema + "].[" + table + "]")) {
          while (rows.next()) {
            byte[] bytes = rows.getBytes(1);
            if (bytes != null)
              data.append(new String(bytes, UTF_8)).append('\n');
          }
        }
      }
    }
    return data.toString();
  }

  @Test
  public void whenAGameChoosesAProviderNotOfferedThenBadRequest() throws Exception {
    HttpResponse<String> response = send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/games"))
        .header("LLM-Provider", "anthropic")
        .header("LLM-API-Key", "k")
        .POST(BodyPublishers.ofString(game))
        .build());
    assertThat(response.statusCode()).isEqualTo(400);
  }

  @Test
  public void whenGetTheRootThenThePage() throws Exception {
    HttpResponse<String> page = send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/"))
        .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
        .build());
    assertThat(page.statusCode()).isEqualTo(200);
    assertThat(page.headers().firstValue("Content-Type")).hasValue("text/html;charset=UTF-8");
    assertThat(page.body()).contains("<title>Kibitzer</title>");
    JsonNode models = DataType.objectMapper.readTree(get("/models").body());
    assertThat(models.path("configured").path("model").asString()).isEqualTo("local-model");
    assertThat(models.path("providers").path(0).path("id").asString()).isEqualTo("gemini");
    assertThat(models.path("providers").size()).isEqualTo(1);
  }

  @Test
  public void whenTheDatabaseIsAsleepThenABrowserIsToldThatKibitzerIsStartingUp() throws Exception {
    // A database which doesn't answer, at a port nothing listens on
    int port;
    try (var socket = new ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    Config asleep = config("testlogin", "Please_hide_me!", port);
    Sealer sealer = Kibitzer.sealer(asleep);
    var games = Kibitzer.games(asleep, sealer);
    Page page = new Page(asleep.model(), games.providers());
    DatabaseWakeup wakeup = Kibitzer.wakeup(asleep);
    HttpInbox inbox = Kibitzer.inbox(games, sealer, page, wakeup);
    try (StateMachine machine = Kibitzer.stateMachine(asleep, inbox, wakeup);
         Listening listening = Kibitzer.serve(machine, inbox, page, Kibitzer.sites(asleep), wakeup::isAwake, 0)) {
      URI root = URI.create("http://localhost:" + listening.port() + "/");
      HttpResponse<String> startingUp = send(HttpRequest.newBuilder(root).header("Accept", "text/html,*/*;q=0.8").build());
      assertThat(startingUp.statusCode()).isEqualTo(503);
      assertThat(startingUp.headers().firstValue("Retry-After")).hasValue("5");
      assertThat(startingUp.headers().firstValue("Cache-Control")).hasValue("no-store");
      assertThat(startingUp.headers().firstValue("Content-Type")).hasValue("text/html;charset=UTF-8");
      assertThat(startingUp.body())
          .contains("<meta http-equiv=\"refresh\" content=\"5\">")
          .contains("Kibitzer starter opp igjen")
          .containsPattern("Det tar omtrent \\d+ sekunder til")
          .doesNotContain("{seconds}", "{wait}", "{retryAfter}");

      // What needs no database is answered as before, and so is a client which doesn't ask for HTML
      assertThat(send(HttpRequest.newBuilder(root).build()).body()).contains("<title>Kibitzer</title>").doesNotContain("starter opp");
      assertThat(send(HttpRequest.newBuilder(root.resolve("/health")).build()).statusCode()).isEqualTo(200);
      assertThat(send(HttpRequest.newBuilder(root.resolve("/models")).header("Accept", "text/html").build()).statusCode()).isEqualTo(200);
    }
  }

  @Test
  public void whenAGameHasAnIllegalMoveThenItIsRefused() throws Exception {
    HttpResponse<String> response = post("/games", "1. e4 e5 2. Ke3 *");
    assertThat(response.statusCode()).isEqualTo(202);
    String location = response.headers().firstValue("Location").orElseThrow();
    JsonNode report = await(location, "Refused");
    assertThat(report.path("error").asString()).isEqualTo("Illegal move Ke3");
    HttpResponse<String> pgn = get(location + "/pgn");
    assertThat(pgn.statusCode()).isEqualTo(409);
    assertThat(pgn.body()).contains("Illegal move Ke3");
  }

  @Test
  public void whenTheTextIsNotAGameThenBadRequest() throws Exception {
    assertThat(post("/games", "Hello, world!").statusCode()).isEqualTo(400);
    assertThat(post("/games", "").statusCode()).isEqualTo(400);
  }

  @Test
  public void whenAnUnknownGameIsLookedUpThenItIsNotFound() throws Exception {
    assertThat(get("/games/" + UUID.randomUUID()).statusCode()).isBetween(400, 499);
    assertThat(get("/games/not-an-id").statusCode()).isEqualTo(400);
  }

  @Test
  public void whenGetTheGamesOfAPlayerOfChessComThenTheMonthsOfThem() throws Exception {
    HttpResponse<String> response = get("/chess.com/fan/games");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(DataType.objectMapper.readTree(response.body()).path("months").path(0).asString()).isEqualTo("2026/12");
  }

  @Test
  public void whenGetTheGamesOfAPlayerOfLichessThenTheLatest() throws Exception {
    HttpResponse<String> response = get("/lichess/fan/games");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode game = DataType.objectMapper.readTree(response.body()).path("games").path(0);
    assertThat(game.path("url").asString()).isEqualTo("https://lichess.org/abcd1234");
    assertThat(game.path("black").path("username").asString()).isEqualTo("Stockfish level 3");
  }

  @Test
  public void whenSearchTheGamesOfLichessByTheirMovesThenTheGamesOfTheExplorer() throws Exception {
    HttpResponse<String> response = get("/lichess/explorer/lichess?play=e2e4,e7e5");
    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode position = DataType.objectMapper.readTree(response.body());
    assertThat(position.path("opening").path("name").asString()).isEqualTo("King's Pawn Game");
    assertThat(position.path("games").path(0).path("url").asString()).isEqualTo("https://lichess.org/top00001");
  }

  @Test
  public void whenGetHealthThenOk() throws Exception {
    assertThat(get("/health").statusCode()).isEqualTo(200);
  }

  /// The report of the game, once it is in the state, which the outboxes get it to after a while
  private static JsonNode await(String location, String status) throws Exception {
    long deadline = System.currentTimeMillis() + 30_000;
    JsonNode report;
    do {
      HttpResponse<String> response = get(location);
      assertThat(response.statusCode()).isEqualTo(200);
      report = DataType.objectMapper.readTree(response.body());
      if (report.path("status").asString().equals(status))
        return report;
      Thread.sleep(100);
    } while (System.currentTimeMillis() < deadline);
    throw new AssertionError("The game is " + report.path("status").asString() + ", not " + status);
  }

  private static HttpResponse<String> get(String path) throws IOException, InterruptedException {
    return send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path)).build());
  }

  private static HttpResponse<String> post(String path, String body) throws IOException, InterruptedException {
    return send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path))
        .header("Content-Type", "application/x-chess-pgn")
        .POST(BodyPublishers.ofString(body))
        .build());
  }

  private static HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
    try (var client = HttpClient.newHttpClient()) {
      return client.send(request, BodyHandlers.ofString());
    }
  }

}
