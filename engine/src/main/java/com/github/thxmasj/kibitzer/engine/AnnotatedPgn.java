package com.github.thxmasj.kibitzer.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/// Writes a game in the Portable Game Notation (PGN), with the engine's annotations of its moves
final class AnnotatedPgn {

  private AnnotatedPgn() {}

  /// A move as written: its text in standard algebraic notation with the annotation symbol, e.g. `Qh5??`, the
  /// comment after it, if any, and a variation of one move in its place, if any
  record WrittenMove(String san, String comment, String variation) {}

  /// Writes a game with its moves annotated, in lines of about 80 characters
  ///
  /// @param fullMove the number of the first move, and whether white moves first
  static String write(Map<String, String> tags, List<WrittenMove> moves, String result, int fullMove, boolean whiteFirst) {
    var out = new StringBuilder();
    tags.forEach((name, value) -> out.append('[').append(name).append(" \"")
        .append(value.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"]\n"));
    out.append('\n');
    var line = new StringBuilder();
    var tokens = new ArrayList<String>();
    boolean white = whiteFirst;
    int number = fullMove;
    boolean needNumber = true;
    for (WrittenMove move : moves) {
      if (white)
        tokens.add(number + ". " + move.san());
      else
        tokens.add(needNumber ? number + "... " + move.san() : move.san());
      needNumber = false;
      if (move.comment() != null) {
        tokens.add("{ " + move.comment().replace("}", ")") + " }");
        needNumber = true;
      }
      if (move.variation() != null) {
        tokens.add("( " + (white ? number + ". " : number + "... ") + move.variation() + " )");
        needNumber = true;
      }
      if (!white)
        number++;
      white = !white;
    }
    tokens.add(result);
    for (String token : tokens) {
      // A move with its number, a comment or a variation is kept on one line, unless it is longer than a line, which
      // is split between words, but never before the end of the comment or the variation
      if (!line.isEmpty() && line.length() + 1 + token.length() > 80) {
        out.append(line).append('\n');
        line.setLength(0);
      }
      for (String word : token.split(" ")) {
        boolean closing = word.equals("}") || word.equals(")");
        if (!line.isEmpty() && !closing && line.length() + 1 + word.length() > 80) {
          out.append(line).append('\n');
          line.setLength(0);
        }
        if (!line.isEmpty())
          line.append(' ');
        line.append(word);
      }
    }
    out.append(line).append('\n');
    return out.toString();
  }

}
