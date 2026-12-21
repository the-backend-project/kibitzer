package com.github.thxmasj.kibitzer.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;

public class AnnotatedPgnTest {

  @Test
  public void writesMoveNumbersAfterCommentsAndVariations() {
    var tags = new LinkedHashMap<String, String>();
    tags.put("White", "A");
    String pgn = AnnotatedPgn.write(tags, List.of(
        new AnnotatedPgn.WrittenMove("e4", "[%eval 0.30]", null),
        new AnnotatedPgn.WrittenMove("f6?", "[%eval 0.90] Mistake. e5 was best.", "e5"),
        new AnnotatedPgn.WrittenMove("d4", null, null),
        new AnnotatedPgn.WrittenMove("g5??", null, null),
        new AnnotatedPgn.WrittenMove("Qh5#", null, null)
    ), "1-0", 1, true);
    assertThat(pgn).isEqualTo("""
        [White "A"]

        1. e4 { [%eval 0.30] } 1... f6? { [%eval 0.90] Mistake. e5 was best. }
        ( 1... e5 ) 2. d4 g5?? 3. Qh5# 1-0
        """);
  }

}
