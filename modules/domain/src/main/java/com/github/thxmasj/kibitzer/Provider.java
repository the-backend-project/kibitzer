package com.github.thxmasj.kibitzer;

import java.net.URI;

/// An API online which a user may choose to sum up a game with, with an API key of their own. Each is reached at the
/// URI of its own, which the user can't change, so that a key is only ever sent to the provider it is for.
///
/// @param id           the name of the provider in requests, e.g. `anthropic`
/// @param title        the name of the provider shown to users
/// @param api          the API of the provider, [LanguageModel#Anthropic] or [LanguageModel#OpenAi]
/// @param defaultModel the model used if the user names none, or null if the user must name one
public enum Provider {

  Anthropic("anthropic", "Claude (Anthropic)", LanguageModel.Anthropic, "https://api.anthropic.com", "claude-opus-5-5"),
  OpenAi("openai", "OpenAI", LanguageModel.OpenAi, "https://api.openai.com/v1", null),
  /// Gemini by its OpenAI compatible API, with a key of Google AI Studio
  Gemini("gemini", "Gemini (Google)", LanguageModel.OpenAi, "https://generativelanguage.googleapis.com/v1beta/openai", null);

  private final String id;
  private final String title;
  private final String api;
  private final URI uri;
  private final String defaultModel;

  Provider(String id, String title, String api, String uri, String defaultModel) {
    this.id = id;
    this.title = title;
    this.api = api;
    this.uri = URI.create(uri);
    this.defaultModel = defaultModel;
  }

  public String id() {
    return id;
  }

  public String title() {
    return title;
  }

  public String api() {
    return api;
  }

  /// The base URI of the API of the provider
  public URI uri() {
    return uri;
  }

  public String defaultModel() {
    return defaultModel;
  }

  /// The provider with the id, or null if there is none
  public static Provider of(String id) {
    for (Provider provider : values())
      if (provider.id.equals(id))
        return provider;
    return null;
  }

}
