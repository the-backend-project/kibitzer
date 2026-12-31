package com.github.thxmasj.kibitzer.engine;

import com.github.thxmasj.kibitzer.Analysis.Classification;
import com.github.thxmasj.kibitzer.Analysis.Move;
import com.github.thxmasj.kibitzer.Analysis.Side;
import com.github.thxmasj.kibitzer.Analysis;
import com.github.thxmasj.kibitzer.Pgn;
import com.github.thxmasj.kibitzer.engine.Stockfish.Score;
import com.github.thxmasj.kibitzer.engine.Stockfish.Search;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/// Analyses a game with Stockfish: every position of the game is searched to the same depth, single-threaded unless
/// configured otherwise, so that the same game is analysed the same way every time. A move is judged by the
/// evaluation of the position after it against the evaluation of the position before it, which is that of the best
/// move.
final class Analyser {

  /// @param path    the executable of Stockfish
  /// @param depth   the depth every position is searched to
  /// @param threads the threads of the engine. More than one makes the analysis faster, but not repeatable.
  /// @param hash    the size of the hash table of the engine, in megabytes
  record Settings(String path, int depth, int threads, int hash) {}

  private final Settings settings;

  Analyser(Settings settings) {
    this.settings = settings;
  }

  /// The analysis of the game, or why it could not be analysed, if one of its moves is illegal
  Analysis analyse(Pgn.Game game, Stockfish engine) {
    String startFen = game.startFen();
    var played = new ArrayList<String>();
    var boards = new ArrayList<Board>();
    // The moves are translated to UCI by the legal moves of each position, which the engine gives
    for (String san : game.moves()) {
      Board board;
      try {
        board = engine.board(startFen, played);
      } catch (IllegalStateException e) {
        // E.g. an invalid FEN, which the engine doesn't answer
        return Analysis.refused("The engine could not read the position: " + e.getMessage());
      }
      try {
        played.add(board.uci(san));
      } catch (IllegalArgumentException e) {
        return Analysis.refused(e.getMessage());
      }
      boards.add(board);
    }
    Board last = engine.board(startFen, played);
    boards.add(last);

    var searches = new ArrayList<Search>();
    for (int i = 0; i <= played.size(); i++)
      searches.add(engine.search(startFen, played.subList(0, i), settings.depth()));

    var moves = new ArrayList<Move>();
    var written = new ArrayList<AnnotatedPgn.WrittenMove>();
    for (int i = 0; i < played.size(); i++) {
      Board before = boards.get(i);
      Board after = boards.get(i + 1);
      Search search = searches.get(i);
      // The scores are from the side making the move
      Score bestScore = search.score();
      Score playedScore = searches.get(i + 1).score().negate();
      String uci = played.get(i);
      boolean best = uci.equals(search.bestMove());
      double winChanceLoss = best ? 0 : Math.max(0, bestScore.winChance() - playedScore.winChance());
      int centipawnLoss = best ? 0 : Math.max(0, bestScore.boundedCentipawns() - playedScore.boundedCentipawns());
      var classification = classify(engine, startFen, played, i, boards, searches, moves, winChanceLoss, best);
      String san = before.san(uci) + suffix(after);
      String bestSan = search.bestMove() != null ? before.san(search.bestMove()) + suffix(engine.board(startFen, append(played.subList(0, i), search.bestMove()))) : san;
      Score whiteScore = before.whiteToMove() ? playedScore : playedScore.negate();
      moves.add(new Move(i + 1, before.fullMove(), before.whiteToMove(), san, best ? san : bestSan, whiteScore.pgn(), centipawnLoss, round(winChanceLoss), classification,
          uci, best || search.bestMove() == null ? uci : search.bestMove(), after.fen()));
      String comment = "[%eval " + whiteScore.pgn() + "]";
      String variation = null;
      String symbol = "";
      switch (classification) {
        case Brilliant -> symbol = "!!";
        case Inaccuracy -> symbol = "?!";
        case Mistake -> symbol = "?";
        case Blunder -> symbol = "??";
        default -> {}
      }
      if (classification == Classification.Brilliant)
        comment += " Brilliant.";
      else if (!symbol.isEmpty() || classification == Classification.Miss) {
        // PGN has no symbol for a miss
        comment += " " + classification + ". " + bestSan + " was best.";
        variation = bestSan;
      }
      written.add(new AnnotatedPgn.WrittenMove(san + symbol, comment, variation));
    }

    var tags = new LinkedHashMap<>(game.tags());
    tags.putIfAbsent("Result", game.result());
    tags.put("Annotator", engine.name() + ", depth " + settings.depth());
    String annotated = AnnotatedPgn.write(tags, written, game.result(), boards.getFirst().fullMove(), boards.getFirst().whiteToMove());
    return new Analysis(
        engine.name(),
        settings.depth(),
        game.tags(),
        game.result(),
        moves,
        side(moves, true),
        side(moves, false),
        annotated,
        null
    );
  }

  /// The classification of the move with the index i, by how much it lowers the chance of winning, and whether it is
  /// brilliant or a miss
  private Classification classify(
      Stockfish engine,
      String startFen,
      List<String> played,
      int i,
      List<Board> boards,
      List<Search> searches,
      List<Move> earlier,
      double winChanceLoss,
      boolean best
  ) {
    Search search = searches.get(i);
    Search reply = searches.get(i + 1);
    double bestWinChance = search.score().winChance();
    double winChance = reply.score().negate().winChance();
    var classification = Classification.of(best, winChanceLoss);
    return switch (classification) {
      case Inaccuracy, Mistake, Blunder -> i > 0 && Classification.miss(earlier.get(i - 1).classification(), classification, bestWinChance, winChance)
          ? Classification.Miss
          : classification;
      case Best, Good -> Classification.brilliant(
          winChanceLoss,
          winChance,
          () -> sacrifice(engine, startFen, played.subList(0, i + 1), boards.get(i), reply.line()),
          () -> best ? winChanceWithout(engine, startFen, played.subList(0, i), boards.get(i), played.get(i)) : bestWinChance
      ) ? Classification.Brilliant : classification;
      default -> classification;
    };
  }

  /// Whether the move gives up a piece: whether the material of the side making it, after the opponent's best reply
  /// and after its own next move in the engine's line, is at least 2 pawns less than before the move, which a
  /// trade or a recapture doesn't make it
  private static boolean sacrifice(Stockfish engine, String startFen, List<String> played, Board before, List<String> line) {
    if (line.isEmpty())
      return false;
    boolean white = before.whiteToMove();
    int balance = before.material(white);
    for (int ply = 1; ply <= Math.min(2, line.size()); ply++) {
      var moves = new ArrayList<>(played);
      moves.addAll(line.subList(0, ply));
      if (balance - engine.board(startFen, moves).material(white) < 2)
        return false;
    }
    return true;
  }

  /// The chance of winning after the best move other than the move, in percent, or 100 if there is no other move, so
  /// that a forced move isn't brilliant
  private double winChanceWithout(Stockfish engine, String startFen, List<String> played, Board before, String move) {
    List<String> others = before.legalMoves().stream().filter(m -> !m.equals(move)).toList();
    if (others.isEmpty())
      return 100;
    return engine.search(startFen, played, settings.depth(), others).score().winChance();
  }

  /// The suffix of a move giving check or mate, by the position after it
  private static String suffix(Board after) {
    return after.isMate() ? "#" : after.check() ? "+" : "";
  }

  private static List<String> append(List<String> moves, String move) {
    var list = new ArrayList<>(moves);
    list.add(move);
    return list;
  }

  private static Side side(List<Move> moves, boolean white) {
    List<Move> own = moves.stream().filter(m -> m.white() == white).toList();
    if (own.isEmpty())
      return new Side(100, 0, 0, 0, 0, 0, 0);
    // The accuracy of a move as Lichess calculates it from the loss of winning chance
    double accuracy = own.stream()
        .mapToDouble(m -> Math.max(0, Math.min(100, 103.1668 * Math.exp(-0.04354 * m.winChanceLoss()) - 3.1669)))
        .average().orElse(100);
    int acpl = (int) Math.round(own.stream().mapToInt(Move::centipawnLoss).average().orElse(0));
    return new Side(
        round(accuracy),
        acpl,
        count(own, Classification.Inaccuracy),
        count(own, Classification.Mistake),
        count(own, Classification.Blunder),
        count(own, Classification.Miss),
        count(own, Classification.Brilliant)
    );
  }

  private static int count(List<Move> moves, Classification classification) {
    return (int) moves.stream().filter(m -> m.classification() == classification).count();
  }

  private static double round(double d) {
    return Double.parseDouble(String.format(Locale.ROOT, "%.1f", d));
  }

}
