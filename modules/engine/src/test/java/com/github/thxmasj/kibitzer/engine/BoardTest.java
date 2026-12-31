package com.github.thxmasj.kibitzer.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

public class BoardTest {

  @Test
  public void translatesBetweenSanAndUciByTheLegalMoves() {
    // White knights on b1 and f3 can both go to d2, rooks on a1 and e1 can't both reach d1
    var board = new Board("4k3/8/8/8/8/5N2/4P3/RN2K2R w KQ - 0 1",
        List.of("b1d2", "f3d2", "e1g1", "a1b1", "e2e4", "h1h8"), false);
    assertThat(board.uci("Nbd2")).isEqualTo("b1d2");
    assertThat(board.uci("Nfd2")).isEqualTo("f3d2");
    assertThat(board.uci("O-O")).isEqualTo("e1g1");
    assertThat(board.uci("e4")).isEqualTo("e2e4");
    assertThatThrownBy(() -> board.uci("Nd2")).hasMessageStartingWith("Ambiguous move Nd2");
    assertThatThrownBy(() -> board.uci("Qd1")).hasMessageStartingWith("Illegal move Qd1");
    assertThat(board.san("b1d2")).isEqualTo("Nbd2");
    assertThat(board.san("e1g1")).isEqualTo("O-O");
    assertThat(board.san("h1h8")).isEqualTo("Rh8");
  }

  @Test
  public void countsTheMaterialOfASideLessTheOther() {
    // White: a queen, a rook, a bishop and seven pawns; black: a queen, a rook, a bishop, a knight and five pawns
    var board = new Board("4kb1r/p2n1ppp/4q3/4p1B1/4P3/1Q6/PPP2PPP/2KR4 w k - 1 16", List.of(), false);
    assertThat(board.material(true)).isEqualTo(-1);
    assertThat(board.material(false)).isEqualTo(1);
  }

}
