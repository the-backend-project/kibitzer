package com.github.thxmasj.kibitzer.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.netty.ByteBufFlux;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;

/// The key of the engine service, without Stockfish: a request with the key gets as far as reading its game, which
/// isn't one here, so that it is refused before an engine is started
public class EngineServiceTest {

  private static DisposableServer server;
  private static HttpClient client;

  @BeforeAll
  public static void setUp() {
    var settings = new EngineService.Settings(new Analyser.Settings("stockfish", 10, 1, 16), 1, Duration.ofMinutes(1), "engine-key");
    server = new EngineService(settings).listen(0);
    client = HttpClient.create().noProxy().baseUrl("http://localhost:" + server.port());
  }

  @AfterAll
  public static void tearDown() {
    if (server != null)
      server.disposeNow();
  }

  @Test
  public void aGameIsReadOnlyWithTheKey() {
    assertThat(post(null)).isEqualTo(401);
    assertThat(post("Bearer another-key")).isEqualTo(401);
    assertThat(post("engine-key")).isEqualTo(401);
    assertThat(post("Bearer engine-key")).isEqualTo(422);
  }

  @Test
  public void theHealthNeedsNoKey() {
    int status = client.get().uri("/health").responseSingle((response, _) -> Mono.just(response.status().code())).block();
    assertThat(status).isEqualTo(200);
  }

  @Test
  public void withoutAKeyEveryRequestIsAuthorized() {
    var settings = new EngineService.Settings(new Analyser.Settings("stockfish", 10, 1, 16), 1, Duration.ofMinutes(1), null);
    assertThat(new EngineService(settings).authorized(null)).isTrue();
  }

  private static int post(String authorization) {
    return client
        .headers(headers -> {
          if (authorization != null)
            headers.set("Authorization", authorization);
        })
        .post().uri("/analyses")
        .send(ByteBufFlux.fromString(Mono.just("Not a game")))
        .responseSingle((response, body) -> body.then(Mono.just(response.status().code())))
        .block();
  }

}
