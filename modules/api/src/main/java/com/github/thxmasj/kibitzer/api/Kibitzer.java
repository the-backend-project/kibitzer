package com.github.thxmasj.kibitzer.api;

import com.github.thxmasj.backend.core.JsonLinesListener;
import com.github.thxmasj.backend.core.StateMachine;
import com.github.thxmasj.backend.core.database.DataSourceBuilder;
import com.github.thxmasj.backend.core.database.Database;
import com.github.thxmasj.backend.core.database.DatabaseWakeup;
import com.github.thxmasj.backend.database.mssql.MssqlDatabase;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import com.github.thxmasj.backend.http.inbox.HttpInbox;
import com.github.thxmasj.backend.http.inbox.HttpServer;
import com.github.thxmasj.backend.http.inbox.NettyHttpServer;
import com.github.thxmasj.kibitzer.Games;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import reactor.core.publisher.Mono;

/// The API of kibitzer: a game posted in PGN is analysed and annotated by the engine service, and then summed up by a
/// language model, run locally or online, with what was good, what was bad and what to improve. Its page, at `/`, is a
/// GUI for it, which also picks the games of a player of chess.com or Lichess, or the games of Lichess that begin with the
/// moves played on a board.
///
/// The API listens without waiting for its database, which, serverless, pauses after a time without connections and
/// takes about a minute to resume. Until the database answers, a browser opening the page is shown one saying that
/// kibitzer is starting up instead (see [Page#startingUp(Duration)]).
///
/// Usage:
///
/// - `kibitzer-api` serves the API on `$PORT` until terminated.
/// - `kibitzer-api migrate` creates the database schema and exits. Run it as a one-off admin process before serving.
public final class Kibitzer {

  private static final Database database = new MssqlDatabase();

  private Kibitzer() {}

  public static void main(String[] args) {
    long t0 = System.nanoTime();
    switch (args.length == 0 ? "serve" : args[0]) {
      case "serve" -> {
        Config config = Config.fromEnvironment(System.getenv());
        Sealer sealer = sealer(config);
        Games games = games(config, sealer);
        Page page = new Page(config.model(), games.providers());
        DatabaseWakeup wakeup = wakeup(config);
        // The state machine runs the entity types of the same inbox the listener is given
        HttpInbox inbox = inbox(games, sealer, page, wakeup);
        StateMachine stateMachine = stateMachine(config, inbox, wakeup);
        // An ordinary cold start, where the database is up, shows no page, as the host holds the requests until the API
        // listens
        wakeup.await(Duration.ofSeconds(3));
        HttpServer.Listening server = serve(stateMachine, inbox, page, sites(config), wakeup::isAwake, config.port());
        System.out.println("Listening on port " + server.port() + " after " + Duration.ofNanos(System.nanoTime() - t0).toMillis() + " ms");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
          server.close(Duration.ofSeconds(10));
          System.out.println("Stopped listening");
          try {
            stateMachine.close();
            System.out.println("Stopped state machine");
          } catch (Exception e) {
            System.err.println("Failed to stop state machine: " + e);
          }
        }));
        server.awaitClosed();
      }
      case "migrate" -> {
        Config config = Config.forMigration(System.getenv());
        migrate(config);
        System.out.println("Migrated schema " + config.schema());
      }
      default -> {
        System.err.println("Usage: kibitzer-api [serve|migrate]");
        System.exit(2);
      }
    }
  }

  /// Creates the schema if it does not exist, and fails if it exists with a different structure
  static void migrate(Config config) {
    if (config.role() == null)
      throw new IllegalArgumentException("Environment variable DATABASE_ROLE is required for migration");
    database.createSchema(new DataSourceBuilder(database, config.database()).build(), config.schema(), config.role())
        .timeout(Duration.ofSeconds(30))
        .block();
  }

  /// The sealer of the credentials of the users' models, with the key configured, or else a random one, which can't
  /// open them once the process stops
  static Sealer sealer(Config config) {
    if (config.credentialsKey() != null)
      return Sealer.of(config.credentialsKey());
    if (!config.providers().isEmpty())
      System.out.println("CREDENTIALS_KEY is not set: the summaries of the models users choose fail if they are not sent before the process stops");
    return Sealer.random();
  }

  static Games games(Config config, Sealer sealer) {
    if (config.engine() == null)
      throw new IllegalArgumentException("Environment variable ENGINE_URL is required");
    var model = config.model();
    return new Games(
        config.engine(),
        config.analysisTimeout(),
        new Forwarder(config.analysisTimeout(), config.engineKey() != null ? Headers.of("Authorization", "Bearer " + config.engineKey()) : Headers.of(), null),
        model,
        config.providers(),
        config.language(),
        config.maxTokens(),
        config.summaryTimeout(),
        new Forwarder(config.summaryTimeout(), model != null ? model.credentials() : Headers.of(), sealer)
    );
  }

  /// The sites the page picks the games from
  static List<GameSite> sites(Config config) {
    return List.of(new ChessCom(config.chessCom()), new Lichess(config.lichess()), new LichessExplorer(config.explorer(), config.lichess(), config.lichessToken()));
  }

  /// The connection pool of the database, which doesn't wait for it, with its wake-up, which connects until a paused
  /// serverless database has resumed, as it is expected to within a minute
  static DatabaseWakeup wakeup(Config config) {
    return new DataSourceBuilder(database, config.database()).buildWaking(Duration.ofSeconds(60), Clock.systemUTC());
  }

  /// The inbox of the API, which answers a browser with the page of [Page#startingUp(Duration)] while the database
  /// wakes up
  static HttpInbox inbox(Games games, Sealer sealer, Page page, DatabaseWakeup wakeup) {
    return Api.inbox(games, sealer).wakeupPage(wakeup, Page.RetryAfter, page::startingUp);
  }

  /// The state machine on the pool of the wake-up, which it closes when it is closed. It names the database, so that
  /// building it doesn't connect, and creates no schema, which the migrate admin process does.
  static StateMachine stateMachine(Config config, HttpInbox inbox, DatabaseWakeup wakeup) {
    return StateMachine.builder(inbox.entityTypes(), database, database.client(wakeup.dataSource()), config.schema())
        .clock(Clock.systemUTC())
        .listener(new JsonLinesListener())
        .build();
  }

  /// @param awake whether the database has answered, until which a browser's navigation to the page is left to the
  ///              inbox, which answers it with the page saying that the API is starting up
  static HttpServer.Listening serve(StateMachine stateMachine, HttpInbox inbox, Page page, List<GameSite> sites, BooleanSupplier awake, int port) {
    return new NettyHttpServer(stateMachine, inbox)
        .filter((request, next) -> {
          if (request.method() == Method.GET && request.uri().getPath().equals("/health"))
            return Mono.just(new HttpResponse<>(200, "OK", Headers.of("Content-Type", "text/plain"), "OK".getBytes(StandardCharsets.UTF_8)));
          if (Page.isNavigation(request) && !awake.getAsBoolean())
            return next.apply(request);
          HttpResponse<byte[]> response = page.respond(request);
          if (response != null)
            return Mono.just(response);
          for (GameSite site : sites) {
            Mono<HttpResponse<byte[]>> games = site.respond(request);
            if (games != null)
              return games;
          }
          return next.apply(request);
        })
        .listen(port);
  }

}
