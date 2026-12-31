package com.github.thxmasj.kibitzer.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.github.thxmasj.kibitzer.Analysis.Classification;
import com.github.thxmasj.kibitzer.Analysis.Move;
import com.github.thxmasj.kibitzer.Analysis;
import com.github.thxmasj.kibitzer.Pgn;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/// Analyses games with Stockfish, which is skipped where it is not installed, as `stockfish` on the path or at
/// `STOCKFISH_PATH`
public class AnalyserTest {

  private static final String path = System.getenv().getOrDefault("STOCKFISH_PATH", "stockfish");
  private static EngineService service;

  @BeforeAll
  public static void setUp() {
    assumeTrue(installed(), "Stockfish is not installed");
    service = new EngineService(new EngineService.Settings(new Analyser.Settings(path, 10, 1, 16), 1, Duration.ofMinutes(1), null));
  }

  private static boolean installed() {
    try {
      Process process = new ProcessBuilder(path).start();
      process.getOutputStream().close();
      return process.waitFor() == 0;
    } catch (IOException | InterruptedException e) {
      return false;
    }
  }

  @Test
  public void findsTheBlunderOfTheScholarsMate() {
    Analysis analysis = service.analyse(Pgn.read("""
        [White "Scholar"]
        [Black "Victim"]

        1. e4 e5 2. Bc4 Nc6 3. Qh5 Nf6 4. Qxf7 1-0
        """));
    assertThat(analysis.error()).isNull();
    assertThat(analysis.engine()).startsWith("Stockfish");
    assertThat(analysis.moves()).extracting(Move::san).containsExactly("e4", "e5", "Bc4", "Nc6", "Qh5", "Nf6", "Qxf7#");
    Move blunder = analysis.moves().get(5);
    assertThat(blunder.classification()).isEqualTo(Classification.Blunder);
    assertThat(blunder.white()).isFalse();
    assertThat(blunder.moveNumber()).isEqualTo(3);
    assertThat(blunder.best()).isIn("g6", "Qe7", "Qf6");
    assertThat(blunder.uci()).isEqualTo("g8f6");
    assertThat(blunder.bestUci()).isIn("g7g6", "d8e7", "d8f6");
    assertThat(blunder.fen()).startsWith("r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq");
    assertThat(analysis.moves().get(6).evaluation()).isEqualTo("#0");
    assertThat(analysis.black().blunders()).isEqualTo(1);
    assertThat(analysis.white().blunders()).isZero();
    assertThat(analysis.annotatedPgn().replaceAll("\\s+", " "))
        .contains("[Annotator \"Stockfish")
        .contains("3... Nf6?? { [%eval #1] Blunder. " + blunder.best() + " was best. } ( 3... " + blunder.best() + " )")
        .contains("4. Qxf7#")
        .endsWith("1-0 ");
  }

  @Test
  public void findsTheBrilliantQueenSacrificeOfTheOperaGame() {
    // Morphy against the Duke of Brunswick and Count Isouard, Paris 1858: the queen is given for mate, where the best
    // other move, Qxb7, wins far less. Searched to the depth of a deployment, since at depth 10 the engine takes Qxb7
    // for completely winning.
    var deep = new EngineService(new EngineService.Settings(new Analyser.Settings(path, 18, 1, 16), 1, Duration.ofMinutes(1), null));
    Analysis analysis = deep.analyse(Pgn.read("""
        [SetUp "1"]
        [FEN "4kb1r/p2n1ppp/4q3/4p1B1/4P3/1Q6/PPP2PPP/2KR4 w k - 1 16"]

        16. Qb8+ Nxb8 17. Rd8# 1-0
        """));
    assertThat(analysis.moves()).extracting(Move::classification)
        .containsExactly(Classification.Brilliant, Classification.Best, Classification.Best);
    assertThat(analysis.white().brilliants()).isEqualTo(1);
    assertThat(analysis.annotatedPgn().replaceAll("\\s+", " ")).contains("16. Qb8+!! { [%eval #1] Brilliant. } 16... Nxb8");
  }

  @Test
  public void takesNoTradeForASacrifice() {
    // Bxc6 gives a bishop for a knight, which is no sacrifice
    Analysis analysis = service.analyse(Pgn.read("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Bxc6 dxc6 *"));
    assertThat(analysis.moves()).extracting(Move::classification).doesNotContain(Classification.Brilliant);
  }

  @Test
  public void findsTheMissOfAQueenLeftHanging() {
    // 2...Qh4 leaves the queen to the knight, which 3. d3 doesn't take
    Analysis analysis = service.analyse(Pgn.read("1. e4 e5 2. Nf3 Qh4 3. d3 *"));
    assertThat(analysis.moves().get(3).classification()).isEqualTo(Classification.Blunder);
    Move miss = analysis.moves().get(4);
    assertThat(miss.classification()).isEqualTo(Classification.Miss);
    assertThat(miss.best()).isEqualTo("Nxh4");
    assertThat(analysis.white().misses()).isEqualTo(1);
    assertThat(analysis.white().blunders()).isZero();
    assertThat(analysis.annotatedPgn().replaceAll("\\s+", " ")).contains("3. d3 { [%eval ").contains("Miss. Nxh4 was best. } ( 3. Nxh4 )");
  }

  @Test
  public void startsFromTheFenOfTheGame() {
    Analysis analysis = service.analyse(Pgn.read("""
        [SetUp "1"]
        [FEN "6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1"]

        1. Ra8# 1-0
        """));
    assertThat(analysis.moves()).extracting(Move::san).containsExactly("Ra8#");
    assertThat(analysis.moves().getFirst().classification()).isEqualTo(Classification.Best);
    assertThat(analysis.moves().getFirst().uci()).isEqualTo("a1a8");
    assertThat(analysis.moves().getFirst().bestUci()).isEqualTo("a1a8");
    assertThat(analysis.moves().getFirst().fen()).startsWith("R5k1/5ppp/8/8/8/8/5PPP/6K1 b - -");
  }

  @Test
  public void refusesAnIllegalMove() {
    Analysis analysis = service.analyse(Pgn.read("1. e4 e5 2. Ke3 *"));
    assertThat(analysis.error()).startsWith("Illegal move Ke3");
  }

}
