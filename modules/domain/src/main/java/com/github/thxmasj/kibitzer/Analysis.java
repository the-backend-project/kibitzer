package com.github.thxmasj.kibitzer;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

/// The analysis of a game by the engine, as the engine service answers it, or why it could not be analysed
///
/// @param engine       the name and version of the engine, e.g. `Stockfish 19`
/// @param depth        the depth every position was searched to
/// @param tags         the tags of the game
/// @param result       the result of the game, e.g. `1-0`
/// @param moves        every move of the game
/// @param white        the play of white
/// @param black        the play of black
/// @param annotatedPgn the game with the engine's evaluation after every move, and the best move in place of every
///                     inaccuracy, mistake and blunder
/// @param error        why the game could not be analysed, e.g. an illegal move, or null if it was
public record Analysis(
    String engine,
    Integer depth,
    Map<String, String> tags,
    String result,
    List<Move> moves,
    Side white,
    Side black,
    String annotatedPgn,
    String error
) {

  /// Why a game could not be analysed
  public static Analysis refused(String error) {
    return new Analysis(null, null, null, null, null, null, null, null, error);
  }

  /// How good a move is, by how much it lowers the chance of winning of the side making it, as Lichess classifies
  /// moves, and the brilliant moves and misses, after chess.com's description of them
  public enum Classification {
    Brilliant, Best, Good, Inaccuracy, Mistake, Miss, Blunder;

    /// @param best          whether the move is the one the engine found best
    /// @param winChanceLoss how much the move lowers the chance of winning, in percentage points
    public static Classification of(boolean best, double winChanceLoss) {
      if (winChanceLoss >= 15)
        return Blunder;
      if (winChanceLoss >= 10)
        return Mistake;
      if (winChanceLoss >= 5)
        return Inaccuracy;
      return best ? Best : Good;
    }

    /// Whether a move is brilliant, as chess.com describes it: a good piece sacrifice, the best or nearly the best
    /// move, after which the side making it isn't in a bad position, and without which it wouldn't be completely
    /// winning. The conditions are checked in this order, and the suppliers called only as far as they are needed.
    ///
    /// @param winChanceLoss    how much the move lowers the chance of winning, at most 2 percentage points
    /// @param winChance        the chance of winning after the move, in percent, at least 50
    /// @param sacrifice        whether the move gives up a piece, which the opponent's best line doesn't give back
    /// @param winChanceWithout the chance of winning after the best other move, in percent, less than 90
    public static boolean brilliant(double winChanceLoss, double winChance, BooleanSupplier sacrifice, DoubleSupplier winChanceWithout) {
      return winChanceLoss <= 2 && winChance >= 50 && sacrifice.getAsBoolean() && winChanceWithout.getAsDouble() < 90;
    }

    /// Whether a move is a miss, as chess.com describes it: a failure to make use of the opponent's mistake, and to
    /// gain a winning position, a chance of winning of 70 percent or more, often for an equal or worse one. A blunder
    /// that leaves the side making it losing, with a chance of winning of less than 30 percent, stays a blunder.
    ///
    /// @param opponentsMove the classification of the opponent's move before it, a mistake or blunder
    /// @param move          the classification of the move by how much it lowers the chance of winning, an
    ///                      inaccuracy, mistake or blunder
    /// @param bestWinChance the chance of winning after the best move, in percent, at least 70
    /// @param winChance     the chance of winning after the move, in percent, less than 70
    public static boolean miss(Classification opponentsMove, Classification move, double bestWinChance, double winChance) {
      return (opponentsMove == Mistake || opponentsMove == Blunder)
          && (move == Inaccuracy || move == Mistake || move == Blunder && winChance >= 30)
          && bestWinChance >= 70 && winChance < 70;
    }
  }

  /// A move of the game
  ///
  /// @param ply            the number of the half-move, from 1
  /// @param moveNumber     the number of the move, as in the PGN
  /// @param white          whether white made it
  /// @param san            the move in standard algebraic notation, e.g. `Nf3`
  /// @param best           the move the engine found best, in standard algebraic notation, or the move itself
  /// @param evaluation     the evaluation after the move, from white's side, as in PGN, e.g. `0.35` or `#-3`
  /// @param centipawnLoss  how much worse the move is than the best one, in centipawns, from 0 to 2000
  /// @param winChanceLoss  how much the move lowers the chance of winning of the side making it, in percentage points
  /// @param classification how good the move is
  /// @param uci            the move in UCI notation, e.g. `g1f3` or `e7e8q`, for a page to draw it on a board
  /// @param bestUci        the move the engine found best, in UCI notation, or the move itself
  /// @param fen            the position after the move, in the Forsyth–Edwards Notation (FEN)
  public record Move(
      int ply,
      int moveNumber,
      boolean white,
      String san,
      String best,
      String evaluation,
      int centipawnLoss,
      double winChanceLoss,
      Classification classification,
      String uci,
      String bestUci,
      String fen
  ) {}

  /// The play of one side
  ///
  /// @param accuracy              the mean of the accuracy of the moves, from 0 to 100, as Lichess calculates the
  ///                              accuracy of a move
  /// @param averageCentipawnLoss  the mean centipawn loss of the moves
  /// @param misses                the misses, which are counted neither as inaccuracies, mistakes nor blunders
  /// @param brilliants            the brilliant moves
  public record Side(double accuracy, int averageCentipawnLoss, int inaccuracies, int mistakes, int blunders, int misses, int brilliants) {}

}
