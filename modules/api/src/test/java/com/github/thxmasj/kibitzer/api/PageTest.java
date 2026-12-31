package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import java.net.URI;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;
import org.junit.jupiter.api.Test;

/// The page, the move generator of its board, chess.js, and the page shown while the database wakes up
public class PageTest {

  private final Page page = new Page(null, Set.of());

  @Test
  public void chessJsIsTheFileOfItsVersionOnNpm() throws Exception {
    HttpResponse<byte[]> response = page.respond(get("/" + Page.ChessJs));
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(response.body()))).isEqualTo(Page.ChessJsSha256);
    assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/javascript");
    assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("immutable");
  }

  @Test
  public void thePageLoadsChessJsFromItsOwnOrigin() {
    HttpResponse<byte[]> response = page.respond(get("/"));
    assertThat(new String(response.body(), UTF_8)).contains("import(\"/" + Page.ChessJs + "\")");
    assertThat(response.headers().firstValue("Content-Security-Policy").orElseThrow()).contains("script-src 'self'");
  }

  @Test
  public void thePageWhileTheDatabaseWakesUpCountsDownTheSecondsLeft() {
    assertThat(page.startingUp(Duration.ofMillis(42_600)))
        .contains("<meta http-equiv=\"refresh\" content=\"" + Page.RetryAfter.toSeconds() + "\">")
        .contains("data-seconds=\"42\">Det tar omtrent 42 sekunder til.");
    assertThat(page.startingUp(Duration.ZERO))
        .contains("data-seconds=\"0\">Det er nesten klart.")
        .doesNotContain("omtrent 0 sekunder");
  }

  @Test
  public void aNavigationIsAGetOfThePageAcceptingHtml() {
    assertThat(Page.isNavigation(get("/", "text/html,application/xhtml+xml"))).isTrue();
    assertThat(Page.isNavigation(get("/index.html", "text/html"))).isTrue();
    assertThat(Page.isNavigation(get("/"))).isFalse();
    assertThat(Page.isNavigation(get("/models", "text/html"))).isFalse();
  }

  private static HttpRequest<byte[]> get(String path, String accept) {
    return new HttpRequest<>(Method.GET, URI.create("http://localhost" + path), Headers.of("Accept", accept), null);
  }

  private static HttpRequest<byte[]> get(String path) {
    return new HttpRequest<>(Method.GET, URI.create("http://localhost" + path), Headers.of(), null);
  }

}
