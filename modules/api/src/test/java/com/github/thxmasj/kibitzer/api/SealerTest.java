package com.github.thxmasj.kibitzer.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.thxmasj.backend.http.Headers;
import java.util.Base64;
import org.junit.jupiter.api.Test;

public class SealerTest {

  private static final String key = Base64.getEncoder().encodeToString(new byte[32]);

  @Test
  public void theHeadersSealedAreOpenedWithTheSameKeyOnly() {
    var headers = Headers.of("Authorization", "Bearer secret-key");
    String sealed = Sealer.of(key).seal(headers);
    assertThat(sealed).doesNotContain("secret");
    assertThat(Sealer.of(key).open(sealed)).isEqualTo(headers);
    assertThat(Sealer.of(key).seal(headers)).as("A nonce of its own").isNotEqualTo(sealed);
    assertThatThrownBy(() -> Sealer.random().open(sealed)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sealer.of(key).open("not sealed")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void theKeyIs32Bytes() {
    assertThatThrownBy(() -> Sealer.of(Base64.getEncoder().encodeToString(new byte[16])))
        .hasMessageContaining("32 bytes");
  }

}
