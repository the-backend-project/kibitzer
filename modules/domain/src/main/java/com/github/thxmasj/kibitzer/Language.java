package com.github.thxmasj.kibitzer;

/// A language a user may choose to have a game summed up in
///
/// @param id       the code of the language in requests, as in ISO 639-1, e.g. `no`
/// @param title    the name of the language the model is asked to write in, e.g. `Norwegian`
/// @param headings the headings of the sections of a summary in the language, in the order of [Section]
public enum Language {

  Norwegian("no", "Norwegian", "Oversikt", "Hva gikk bra", "Hva gikk galt", "Hva kan forbedres"),
  English("en", "English", "Overview", "What went well", "What went wrong", "What to improve"),
  Polish("pl", "Polish", "Przegląd", "Co poszło dobrze", "Co poszło źle", "Co poprawić");

  /// The sections of a summary
  enum Section {
    Overview, WentWell, WentWrong, ToImprove
  }

  private final String id;
  private final String title;
  private final String[] headings;

  Language(String id, String title, String... headings) {
    if (headings.length != Section.values().length)
      throw new IllegalArgumentException("A heading for each section is required");
    this.id = id;
    this.title = title;
    this.headings = headings;
  }

  /// The name of the language the model is asked to write in
  String title() {
    return title;
  }

  /// The heading of the section in the language
  String heading(Section section) {
    return headings[section.ordinal()];
  }

  /// The language with the name, whatever its case, e.g. `Polish`, or null if there is none
  static Language ofTitle(String title) {
    for (Language language : values())
      if (language.title.equalsIgnoreCase(title))
        return language;
    return null;
  }

  /// The language with the code, or null if there is none
  public static Language of(String id) {
    for (Language language : values())
      if (language.id.equals(id))
        return language;
    return null;
  }

}
