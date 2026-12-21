package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import com.github.thxmasj.kibitzer.LanguageModel;
import com.github.thxmasj.kibitzer.Provider;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// The page of the API, a GUI to paste or upload a game, choose the model which sums it up, and follow its analysis,
/// and the models it offers. It is served apart from the inbox, as neither is a request to the games.
///
/// | Request       | Response                                                                                 |
/// |---------------|------------------------------------------------------------------------------------------|
/// | `GET /`       | `200 OK` with the page                                                                   |
/// | `GET /models` | `200 OK` with the model configured, if any, and the providers a user may choose a model of |
final class Page {

  private final byte[] page;
  private final byte[] models;

  /// @param model     the model configured, or null if there is none
  /// @param providers the providers a user may choose a model of
  Page(LanguageModel model, Set<Provider> providers) {
    this.page = resource("index.html");
    var offered = new ArrayList<Map<String, Object>>();
    for (Provider provider : Provider.values()) {
      if (!providers.contains(provider))
        continue;
      var p = new LinkedHashMap<String, Object>();
      p.put("id", provider.id());
      p.put("title", provider.title());
      p.put("defaultModel", provider.defaultModel());
      offered.add(p);
    }
    var body = new LinkedHashMap<String, Object>();
    body.put("configured", model != null ? Map.of("model", model.model()) : null);
    body.put("providers", List.copyOf(offered));
    this.models = DataType.objectMapper.writeValueAsString(body).getBytes(UTF_8);
  }

  /// The response to the request, or null if it isn't one of the page
  HttpResponse<byte[]> respond(HttpRequest<byte[]> request) {
    if (request.method() != Method.GET)
      return null;
    return switch (request.uri().getPath()) {
      case "/", "/index.html" -> new HttpResponse<>(200, "OK", Headers.of(
          "Content-Type", "text/html;charset=UTF-8",
          "Cache-Control", "no-cache",
          // The page loads nothing but itself, and talks only to the API
          "Content-Security-Policy", "default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; form-action 'none'; frame-ancestors 'none'; base-uri 'none'",
          "Referrer-Policy", "no-referrer",
          "X-Content-Type-Options", "nosniff"
      ), page);
      case "/models" -> new HttpResponse<>(200, "OK", Headers.of("Content-Type", "application/json;charset=UTF-8"), models);
      default -> null;
    };
  }

  private static byte[] resource(String name) {
    try (InputStream in = Page.class.getResourceAsStream(name)) {
      if (in == null)
        throw new IllegalStateException("The resource " + name + " of the page is missing");
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

}
