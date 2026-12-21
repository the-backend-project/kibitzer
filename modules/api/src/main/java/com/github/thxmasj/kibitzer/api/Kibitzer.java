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
import reactor.core.publisher.Mono;

/// The API of kibitzer: a game posted in PGN is analysed and annotated by the engine service, and then summed up by a
/// language model, run locally or online, with what was good, what was bad and what to improve.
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
        // The state machine runs the entity types of the same inbox the listener is given
        HttpInbox inbox = Api.inbox(games(config));
        StateMachine stateMachine = stateMachine(config, inbox);
        HttpServer.Listening server = serve(stateMachine, inbox, config.port());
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
        Config config = Config.fromEnvironment(System.getenv());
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

  static Games games(Config config) {
    if (config.engine() == null)
      throw new IllegalArgumentException("Environment variable ENGINE_URL is required");
    var model = config.model();
    return new Games(
        config.engine(),
        config.analysisTimeout(),
        new Forwarder(config.analysisTimeout(), Headers.of()),
        model,
        config.summaryTimeout(),
        model != null ? new Forwarder(config.summaryTimeout(), model.credentials()) : null
    );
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

  static HttpServer.Listening serve(StateMachine stateMachine, HttpInbox inbox, int port) {
    return new NettyHttpServer(stateMachine, inbox)
        .filter((request, next) -> request.method() == Method.GET && request.uri().getPath().equals("/health")
            ? Mono.just(new HttpResponse<>(200, "OK", Headers.of("Content-Type", "text/plain"), "OK".getBytes(StandardCharsets.UTF_8)))
            : next.apply(request))
        .listen(port);
  }

}
