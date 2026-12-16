package com.github.thxmasj.kibitzer.engine;

import java.time.Duration;
import reactor.netty.DisposableServer;

/// The engine service of kibitzer, which analyses the games the API sends it with Stockfish. It is stateless, and runs
/// where Stockfish is installed.
///
/// Usage: `kibitzer-engine` serves the engine service on `$PORT` until terminated.
public final class Engine {

  private Engine() {}

  public static void main(String[] args) {
    long t0 = System.nanoTime();
    Config config = Config.fromEnvironment(System.getenv());
    DisposableServer server = new EngineService(config.settings()).listen(config.port());
    System.out.println("Engine service listening on port " + server.port() + " after " + Duration.ofNanos(System.nanoTime() - t0).toMillis() + " ms");
    Runtime.getRuntime().addShutdownHook(new Thread(() -> server.disposeNow(Duration.ofSeconds(10))));
    server.onDispose().block();
  }

}
