package com.github.thxmasj.kibitzer.api;

import com.github.thxmasj.backend.core.JsonLinesListener;
import com.github.thxmasj.backend.core.StateMachine;
import com.github.thxmasj.backend.core.database.DataSourceBuilder;
import com.github.thxmasj.backend.core.database.Database;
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
import reactor.core.publisher.Mono;

/// The API of kibitzer: a game posted in PGN is analysed and annotated by the engine service, and then summed up by a
/// language model, run locally or online, with what was good, what was bad and what to improve. Its page, at `/`, is a
/// GUI for it, which also picks the games of a player of chess.com or Lichess, or the games of Lichess that begin with the
/// moves played on a board.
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
        // The state machine runs the entity types of the same inbox the listener is given
        HttpInbox inbox = Api.inbox(games, sealer);
        StateMachine stateMachine = stateMachine(config, inbox);
        HttpServer.Listening server = serve(stateMachine, inbox, new Page(config.model(), games.providers()), sites(config), config.port());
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

  static StateMachine stateMachine(Config config, HttpInbox inbox) {
    return new StateMachine(
        null,
        inbox.entityTypes(),
        new DataSourceBuilder(database, config.database()).buildPooled(),
        null, // The schema is created by the migrate admin process
        config.schema(),
        null,
        Clock.systemUTC(),
        new JsonLinesListener()
    );
  }

  static HttpServer.Listening serve(StateMachine stateMachine, HttpInbox inbox, Page page, List<GameSite> sites, int port) {
    return new NettyHttpServer(stateMachine, inbox)
        .filter((request, next) -> {
          if (request.method() == Method.GET && request.uri().getPath().equals("/health"))
            return Mono.just(new HttpResponse<>(200, "OK", Headers.of("Content-Type", "text/plain"), "OK".getBytes(StandardCharsets.UTF_8)));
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
