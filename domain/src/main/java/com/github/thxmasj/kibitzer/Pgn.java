package com.github.thxmasj.kibitzer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/// Reads games in the Portable Game Notation (PGN). It checks the syntax only: whether the moves are legal is told by
/// the engine, which knows the rules.
public final class Pgn {

  /// The longest PGN accepted, which is stored in the event log
  static final int maxLength = 64 * 1024;
  /// The most half-moves accepted, as the engine searches every position
  static final int maxPlies = 600;

  private static final Pattern tagPattern = Pattern.compile("\\[\\s*([A-Za-z0-9_]+)\\s+\"((?:[^\"\\\\]|\\\\.)*)\"\\s*]");
  private static final Pattern sanPattern = Pattern.compile(
      "(O-O(-O)?|0-0(-0)?|[NBRQK]?[a-h]?[1-8]?x?[a-h][1-8](=?[NBRQ])?)[+#]?[!?]*"
  );
  private static final Pattern moveNumberPattern = Pattern.compile("[0-9]+\\.*");
  private static final List<String> results = List.of("1-0", "0-1", "1/2-1/2", "*");

  private Pgn() {}

  /// A game: its tags in the order given, its moves in standard algebraic notation without annotations, and its
  /// result
  public record Game(Map<String, String> tags, List<String> moves, String result) {

    /// The position the game starts from, or null for the standard starting position
    public String startFen() {
      return "1".equals(tags.get("SetUp")) || tags.containsKey("FEN") ? tags.get("FEN") : null;
    }
  }

  /// Reads one game. Comments, variations and annotations are skipped.
  ///
  /// @throws IllegalArgumentException if the text is not one game in PGN
  public static Game read(String text) {
    if (text == null || text.isBlank())
      throw new IllegalArgumentException("No game");
    if (text.length() > maxLength)
      throw new IllegalArgumentException("A game is at most " + maxLength + " characters");
    var tags = new LinkedHashMap<String, String>();
    var moves = new ArrayList<String>();
    String result = null;
    int i = text.startsWith("﻿") ? 1 : 0;
    int n = text.length();
    while (i < n) {
      char c = text.charAt(i);
      if (Character.isWhitespace(c)) {
        i++;
      } else if (result != null) {
        throw new IllegalArgumentException("More than one game, or text after the result");
      } else if (c == '[') {
        if (!moves.isEmpty())
          throw new IllegalArgumentException("A tag after the moves");
        int end = text.indexOf('\n', i);
        String line = text.substring(i, end < 0 ? n : end).strip();
        var matcher = tagPattern.matcher(line);
        if (!matcher.matches())
          throw new IllegalArgumentException("Invalid tag: " + abbreviate(line));
        tags.put(matcher.group(1), matcher.group(2).replace("\\\"", "\"").replace("\\\\", "\\"));
        i = end < 0 ? n : end;
      } else if (c == '{') {
        int end = text.indexOf('}', i);
        if (end < 0)
          throw new IllegalArgumentException("A comment which is not closed");
        i = end + 1;
      } else if (c == ';' || c == '%') {
        int end = text.indexOf('\n', i);
        i = end < 0 ? n : end;
      } else if (c == '(') {
        i = skipVariation(text, i);
      } else if (c == ')') {
        throw new IllegalArgumentException("A variation which is not opened");
      } else {
        int end = i;
        while (end < n && !Character.isWhitespace(text.charAt(end)) && "{(;)".indexOf(text.charAt(end)) < 0)
          end++;
        String token = text.substring(i, end);
        i = end;
        // A move number may be written together with the move, as in 1.e4
        var number = moveNumberPattern.matcher(token);
        if (number.lookingAt() && number.end() < token.length() && token.charAt(number.end() - 1) == '.')
          token = token.substring(number.end());
        if (moveNumberPattern.matcher(token).matches() || token.startsWith("$") || token.matches("[!?]+")) {
          continue;
        }
        if (results.contains(token)) {
          result = token;
        } else if (sanPattern.matcher(token).matches()) {
          moves.add(token.replaceAll("[+#!?]+$", "").replace('0', 'O'));
          if (moves.size() > maxPlies)
            throw new IllegalArgumentException("A game has at most " + maxPlies + " half-moves");
        } else {
          throw new IllegalArgumentException("Not a move: " + abbreviate(token));
        }
      }
    }
    if (moves.isEmpty())
      throw new IllegalArgumentException("A game without moves");
    return new Game(tags, moves, result != null ? result : tags.getOrDefault("Result", "*"));
  }

  private static int skipVariation(String text, int start) {
    int depth = 0;
    for (int i = start; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '{') {
        int end = text.indexOf('}', i);
        if (end < 0)
          break;
        i = end;
      } else if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        return i + 1;
      }
    }
    throw new IllegalArgumentException("A variation which is not closed");
  }

  private static String abbreviate(String s) {
    return s.length() > 40 ? s.substring(0, 40) + "..." : s;
  }

}
