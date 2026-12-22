package com.github.thxmasj.kibitzer.engine;

import java.time.Duration;
import java.util.Map;

/// The configuration of the engine service, read from environment variables
record Config(int port, EngineService.Settings settings) {

  static Config fromEnvironment(Map<String, String> env) {
    return new Config(
        Integer.parseInt(env.getOrDefault("PORT", "8080")),
        new EngineService.Settings(
            new Analyser.Settings(
                env.getOrDefault("STOCKFISH_PATH", "stockfish"),
                Integer.parseInt(env.getOrDefault("ENGINE_DEPTH", "18")),
                Integer.parseInt(env.getOrDefault("ENGINE_THREADS", "1")),
                Integer.parseInt(env.getOrDefault("ENGINE_HASH_MB", "64"))
            ),
            Integer.parseInt(env.getOrDefault("ENGINE_CONCURRENCY", "1")),
            Duration.ofSeconds(Long.parseLong(env.getOrDefault("ENGINE_TIMEOUT_SECONDS", "540"))),
            blankToNull(env.get("ENGINE_KEY"))
        )
    );
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s;
  }

}
