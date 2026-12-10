package com.github.thxmasj.kibitzer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

public class PgnTest {

  @Test
  public void readsTagsMovesAndResultSkippingCommentsVariationsAndAnnotations() {
    var game = Pgn.read("""
        [Event "Club \\"Open\\""]
        [White "A"]
        [Black "B"]
        [Result "1-0"]

        1. e4 {best by test} e5 2.Nf3 Nc6 (2... d6 3. d4 (3. Bc4)) 3. Bb5 a6?! $6 ; Morphy
        4. Ba4 Nf6 5. O-O Be7 6. Re1+ 0-0 7. e8=Q# 1-0
        """);
    assertThat(game.tags()).containsEntry("Event", "Club \"Open\"").containsEntry("White", "A");
    assertThat(game.moves()).containsExactly("e4", "e5", "Nf3", "Nc6", "Bb5", "a6", "Ba4", "Nf6", "O-O", "Be7", "Re1", "O-O", "e8=Q");
    assertThat(game.result()).isEqualTo("1-0");
    assertThat(game.startFen()).isNull();
  }

  @Test
  public void refusesWhatIsNotOneGame() {
    assertThatThrownBy(() -> Pgn.read("")).hasMessage("No game");
    assertThatThrownBy(() -> Pgn.read("[Event \"x\"]\n*")).hasMessage("A game without moves");
    assertThatThrownBy(() -> Pgn.read("1. e4 e5 1-0\n\n1. d4 *")).hasMessage("More than one game, or text after the result");
    assertThatThrownBy(() -> Pgn.read("1. e4 hello")).hasMessage("Not a move: hello");
    assertThatThrownBy(() -> Pgn.read("1. e4 { open")).hasMessage("A comment which is not closed");
    assertThatThrownBy(() -> Pgn.read("1. e4 (1. d4")).hasMessage("A variation which is not closed");
  }

}
