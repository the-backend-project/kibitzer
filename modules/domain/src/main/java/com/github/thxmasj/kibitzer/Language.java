package com.github.thxmasj.kibitzer;

/// A language a user may choose to have a game summed up in
///
/// @param id    the code of the language in requests, as in ISO 639-1, e.g. `no`
/// @param title the name of the language the model is asked to write in, e.g. `Norwegian`
public enum Language {

  Norwegian("no", "Norwegian"),
  English("en", "English"),
  Polish("pl", "Polish");

  private final String id;
  private final String title;

  Language(String id, String title) {
    this.id = id;
    this.title = title;
  }

  /// The name of the language the model is asked to write in
  String title() {
    return title;
  }

  /// The language with the code, or null if there is none
  public static Language of(String id) {
    for (Language language : values())
      if (language.id.equals(id))
        return language;
    return null;
  }

}
