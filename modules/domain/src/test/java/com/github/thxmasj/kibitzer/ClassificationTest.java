package com.github.thxmasj.kibitzer;

import static com.github.thxmasj.kibitzer.Analysis.Classification.Best;
import static com.github.thxmasj.kibitzer.Analysis.Classification.Blunder;
import static com.github.thxmasj.kibitzer.Analysis.Classification.Good;
import static com.github.thxmasj.kibitzer.Analysis.Classification.Inaccuracy;
import static com.github.thxmasj.kibitzer.Analysis.Classification.Mistake;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.thxmasj.kibitzer.Analysis.Classification;
import org.junit.jupiter.api.Test;

public class ClassificationTest {

  @Test
  public void aBrilliantMoveIsANearlyBestSacrificeThatIsNeededAndDoesNotLose() {
    assertThat(Classification.brilliant(0, 100, () -> true, () -> 70)).isTrue();
    assertThat(Classification.brilliant(2, 50, () -> true, () -> 89.9)).isTrue();
    assertThat(Classification.brilliant(2.1, 100, () -> true, () -> 70)).as("not nearly the best").isFalse();
    assertThat(Classification.brilliant(0, 49.9, () -> true, () -> 40)).as("a bad position after it").isFalse();
    assertThat(Classification.brilliant(0, 100, () -> false, () -> 70)).as("no sacrifice").isFalse();
    assertThat(Classification.brilliant(0, 100, () -> true, () -> 90)).as("completely winning without it").isFalse();
  }

  @Test
  public void searchesNoFurtherThanNeeded() {
    assertThat(Classification.brilliant(5, 100, () -> { throw new AssertionError(); }, () -> { throw new AssertionError(); })).isFalse();
    assertThat(Classification.brilliant(0, 100, () -> false, () -> { throw new AssertionError(); })).isFalse();
  }

  @Test
  public void aMissLeavesTheWinningPositionTheOpponentsMistakeGave() {
    assertThat(Classification.miss(Mistake, Inaccuracy, 75, 65)).isTrue();
    assertThat(Classification.miss(Blunder, Mistake, 95, 60)).isTrue();
    assertThat(Classification.miss(Blunder, Blunder, 95, 30)).isTrue();
    assertThat(Classification.miss(Inaccuracy, Mistake, 95, 60)).as("no mistake to make use of").isFalse();
    assertThat(Classification.miss(Blunder, Good, 75, 71)).as("still winning").isFalse();
    assertThat(Classification.miss(Blunder, Best, 95, 95)).isFalse();
    assertThat(Classification.miss(Blunder, Mistake, 69, 55)).as("never winning").isFalse();
    assertThat(Classification.miss(Blunder, Blunder, 95, 29)).as("a blunder that loses").isFalse();
  }

}
