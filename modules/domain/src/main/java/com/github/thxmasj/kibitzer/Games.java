package com.github.thxmasj.kibitzer;

import static com.github.thxmasj.backend.core.EntitySelector.entityIdFromSession;
import static com.github.thxmasj.backend.core.EntitySelector.newEntityId;
import static com.github.thxmasj.backend.core.EntityType.Begin;
import static com.github.thxmasj.backend.core.TransitionModelBuilder.WithEvent.onEvent;
import static com.github.thxmasj.backend.core.Tuples.tuple;
import static com.github.thxmasj.backend.core.Validated.invalid;
import static com.github.thxmasj.backend.core.Validated.valid;
import static com.github.thxmasj.backend.http.inbox.HttpInbox.Request;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.thxmasj.kibitzer.Analysis.Move;
import com.github.thxmasj.kibitzer.Analysis.Side;
import com.github.thxmasj.kibitzer.LanguageModel.Summary;
import com.github.thxmasj.backend.core.DataType;
import com.github.thxmasj.backend.core.EntityType;
import com.github.thxmasj.backend.core.EventLog;
import com.github.thxmasj.backend.core.EventType;
import com.github.thxmasj.backend.core.Severity;
import com.github.thxmasj.backend.core.State;
import com.github.thxmasj.backend.core.TransitionModel;
import com.github.thxmasj.backend.core.Validated;
import com.github.thxmasj.backend.http.Headers;
import com.github.thxmasj.backend.http.HttpRequest;
import com.github.thxmasj.backend.http.HttpRequest.Method;
import com.github.thxmasj.backend.http.HttpResponse;
import com.github.thxmasj.backend.http.inbox.ResponseEventType;
import com.github.thxmasj.backend.http.outbox.HttpClient;
import com.github.thxmasj.backend.http.outbox.HttpOutbox;
import com.github.thxmasj.backend.transport.outbox.AtLeastOnce;
import com.github.thxmasj.backend.transport.outbox.AtLeastOnceDispatcher;
import com.github.thxmasj.backend.transport.outbox.DispatchContext;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.JacksonException;

/// The games, an entity type with an entity for every game submitted. A game is analysed by the engine service and
/// then summed up by a language model, each by a request of an at-least-once outbox, which is stored
/// in the transaction of the transition sending it and sent again until it is answered. Analysing a game, and summing
/// it up, can be repeated, so a request sent twice does no harm.
///
/// A game is summed up by the model its submission chose, of a [Provider] with the user's key, or else by the model
/// configured, if there is one, in the [Language] its submission chose, or else in the language configured.
///
/// ```
/// Begin --Game submitted--> Analysing --Game analysed--> Summarising --Game summarised--> Summarised
///                                     --Game analysed only--> Analysed, without a language model
///                                     --Analysis refused--> Refused, e.g. for an illegal move
/// ```
///
/// A game is looked up in any state, by an event which is not stored. The game answers the request that submits it,
/// and those that look it up, on the requests of the inbox, whatever the requests are: the API routes its requests
/// to the games and makes its responses of the answers.
public final class Games {

  static final UUID Id = UUID.fromString("3b0f6c2e-8d41-4a7f-9e15-c6a2d8f4b071");

  /// The states of a game, whose names the lookups answer with
  public enum States implements State {
    Analysing, Summarising, Analysed, Summarised, Refused
  }

  /// What a lookup of a game answers with
  ///
  /// @param status   the state of the game, e.g. `Summarised`
  /// @param language the code of the [Language] its submission chose to have it summed up in, e.g. `pl`, or null for
  ///                 the language configured
  /// @param error    why the game could not be analysed, if it was refused
  public record Report(
      UUID id,
      String status,
      Map<String, String> tags,
      String result,
      String engine,
      Integer depth,
      Side white,
      Side black,
      List<Move> moves,
      String annotatedPgn,
      String summary,
      String summaryModel,
      String language,
      String error
  ) {}

  /// A game submitted
  ///
  /// @param pgn      the game in PGN, whose syntax is valid
  /// @param model    the model the user chose to sum it up, or null for the model configured, if any
  /// @param language the code of the [Language] the user chose to have it summed up in, e.g. `no`, or null for the
  ///                 language configured, as in the games submitted before a language could be chosen
  public record Submission(String pgn, ModelChoice model, String language) {}

  /// A model of a provider, chosen by a user with a key of their own
  ///
  /// @param provider    the id of the [Provider], e.g. `anthropic`
  /// @param model       the model, e.g. `claude-opus-5-5`
  /// @param credentials the headers of the credentials of the model, sealed by the API, so that the key isn't stored in
  ///                    the clear, and opened by the HTTP client of the outbox as it sends the request
  public record ModelChoice(String provider, String model, String credentials) {

    @Override
    public String toString() {
      return "ModelChoice[provider=" + provider + ", model=" + model + "]";
    }

  }

  public static final EventType<Submission, Submission> GameSubmitted = EventType.of(
      "Game submitted",
      UUID.fromString("5c7e1a93-2f48-4d06-b8e1-7a3c9d2f5e14"),
      DataType.json(Submission.class)
  );
  /// The answer of the engine service, which the transition on it turns into one of the events below
  static final EventType<Analysis, Analysis> AnalysisReceived = EventType.of(
      "Analysis received",
      UUID.fromString("e4a8b2d6-1c93-4f57-a0e8-3d6b9f1c7a25"),
      DataType.json(Analysis.class)
  );
  static final EventType<Analysis, Analysis> GameAnalysed = EventType.of(
      "Game analysed",
      UUID.fromString("9d2f6a41-7e3b-4c85-b1a9-5f8e2c4d6b37"),
      DataType.json(Analysis.class)
  );
  /// The game analysed, which isn't summed up, as its submission chose no model and none is configured
  static final EventType<Analysis, Analysis> GameAnalysedOnly = EventType.of(
      "Game analysed only",
      UUID.fromString("b8c4e2a7-3d95-4f16-a7e3-9c1d5b8f2a64"),
      DataType.json(Analysis.class)
  );
  static final EventType<String, String> AnalysisRefused = EventType.of(
      "Analysis refused",
      UUID.fromString("1f6b3e8a-4d27-4a91-8c5e-b7d0a2f9e648"),
      DataType.string()
  );
  static final EventType<Summary, Summary> GameSummarised = EventType.of(
      "Game summarised",
      UUID.fromString("7a3d9c15-6b82-4e40-9f2a-c8e1b5d3a759"),
      DataType.json(Summary.class)
  );
  /// A lookup of a game, in any state, which is not stored
  public static final EventType.NotStored<Void, Void> GameLookedUp = EventType.notStored(
      "Game looked up",
      UUID.fromString("c2e8f4a6-9b15-4d73-a6c0-1e9d7b3f5a86")
  );

  /// The answer to the request submitting a game: the id of the game, which is being analysed
  public static final ResponseEventType<String> GameAccepted = new ResponseEventType<>(
      "Game accepted",
      UUID.fromString("4e9a1c7d-3f62-4b08-9d5e-a2c6f8b1d397"),
      DataType.string()
  );
  /// The answer to a lookup of a game: its report
  public static final ResponseEventType<Report> GameReported = new ResponseEventType<>(
      "Game reported",
      UUID.fromString("8b5d2f9e-1a46-4c37-b0e9-6d4a3c8f2e18"),
      DataType.json(Report.class)
  );

  /// What a summary is asked for with: the analysis, the model, and the sealed credentials of a user's model
  private record SummaryInput(Analysis analysis, LanguageModel model, String credentials) {

    HttpRequest<String> request() {
      HttpRequest<String> request = model.request(analysis);
      return credentials == null
          ? request
          : HttpRequest.create(request.method(), request.uri(), request.headers().with(LanguageModel.CredentialsHeader, credentials), request.body());
    }

  }

  private final EntityType entityType;
  private final AtLeastOnceDispatcher<String, HttpRequest<String>> analyses;
  private final AtLeastOnceDispatcher<SummaryInput, HttpRequest<String>> summaries;
  private final LanguageModel model;
  private final Map<Provider, URI> providers;
  private final String language;
  private final int maxTokens;

  /// @param engine          the base URI of the engine service
  /// @param analysisTimeout the longest an analysis may take, after which it is sent again
  /// @param engineClient    the HTTP client the games are sent to the engine service with
  /// @param model           the language model configured, which sums up the games whose submissions choose none, or
  ///                        null if those are not summed up
  /// @param providers       the providers a user may choose a model of, with the base URIs of their APIs
  /// @param language        the language the summaries of the games whose submissions choose none are written in by the
  ///                        models users choose, e.g. `Norwegian`, as the model configured has a language of its own
  /// @param maxTokens       the most tokens the models users choose may answer with
  /// @param summaryTimeout  the longest a summary may take, after which it is asked for again
  /// @param modelClient     the HTTP client the summaries are requested with, which adds the credentials of the models
  public Games(
      URI engine,
      Duration analysisTimeout,
      HttpClient engineClient,
      LanguageModel model,
      Map<Provider, URI> providers,
      String language,
      int maxTokens,
      Duration summaryTimeout,
      HttpClient modelClient
  ) {
    this.model = model;
    this.providers = Map.copyOf(providers);
    this.language = language;
    this.maxTokens = maxTokens;
    this.entityType = EntityType.of("Game", Id, this::transitions);
    AtLeastOnce<HttpRequest<String>> analysis = HttpOutbox.atLeastOnce()
        .requestPayloadType(DataType.string())
        .responsePayloadType(DataType.json(Analysis.class))
        .forwarder(engineClient)
        .inflightTimeout(analysisTimeout)
        .processType(entityType)
        .contentParser(Games::analysis)
        .onSuccess(AnalysisReceived, HttpResponse::body)
        // A game the engine refuses is answered too, as the refusal is as final as an analysis
        .isAccepted(r -> r.statusCode() == 200 || r.statusCode() == 422)
        // A wrong key of the engine service is a mistake of the deployment, which the games wait for to be put right
        .isFailureTransient(r -> r.statusCode() >= 500 || r.statusCode() == 401)
        .isRejectedByInvalidResponse(d -> d.t1().statusCode() >= 400)
        .isFailureByInvalidResponseTransient(d -> LanguageModel.isTransient(d.t1().statusCode()) || d.t1().statusCode() == 401)
        .isAttemptAvailable(retry -> retry.now().isBefore(retry.enqueueTime().plusDays(1)))
        .backoffAlgorithm(_ -> Duration.ofSeconds(30))
        .build("Analysis", UUID.fromString("6e1c8a3f-5d29-4b74-a8f0-2b9e7d4c1a63"));
    this.analyses = AtLeastOnceDispatcher.of(
        analysis,
        (String pgn) -> HttpRequest.create(Method.POST, resolve(engine, "analyses"), Headers.of("Content-Type", "application/x-chess-pgn"), pgn)
    );
    AtLeastOnce<HttpRequest<String>> summary = HttpOutbox.atLeastOnce()
        .requestPayloadType(DataType.string())
        .responsePayloadType(DataType.json(Summary.class))
        .forwarder(modelClient)
        .inflightTimeout(summaryTimeout)
        .processType(entityType)
        .contentParser(LanguageModel::parse)
        .onSuccess(GameSummarised, HttpResponse::body)
        .isAccepted(r -> r.statusCode() == 200)
        .isFailureTransient(r -> LanguageModel.isTransient(r.statusCode()))
        .isRejectedByInvalidResponse(d -> d.t1().statusCode() >= 400)
        .isFailureByInvalidResponseTransient(d -> LanguageModel.isTransient(d.t1().statusCode()))
        .isAttemptAvailable(retry -> retry.now().isBefore(retry.enqueueTime().plusHours(6)))
        .backoffAlgorithm(retry -> Duration.ofSeconds(Math.min(600, 15L << (int) Math.min(5, retry.attemptNumber()))))
        .build("Summary", UUID.fromString("2d7f4b9a-8c31-4e65-b9d2-7a1e5c3f8b40"));
    this.summaries = AtLeastOnceDispatcher.of(summary, SummaryInput::request);
  }

  /// The games of the entity types only, e.g. for a diagram or a backoffice, whose requests are not sent
  public static Games model() {
    var model = new LanguageModel(LanguageModel.OpenAi, URI.create("http://localhost"), "model", null, "English", 1);
    return new Games(URI.create("http://localhost"), Duration.ofMinutes(10), null, model, Map.of(), "English", 1, Duration.ofMinutes(5), null);
  }

  public EntityType entityType() {
    return entityType;
  }

  /// The providers a user may choose a model of
  public Set<Provider> providers() {
    return providers.keySet();
  }

  /// The model which sums up the game submitted, the one its submission chose or else the one configured, or null if
  /// it isn't summed up
  private SummaryInput summaryInput(Analysis analysis, EventLog log) {
    Submission submission = log.one(GameSubmitted);
    Language chosenLanguage = Language.of(submission.language());
    ModelChoice choice = submission.model();
    if (choice == null)
      return model != null ? new SummaryInput(analysis, chosenLanguage != null ? model.in(chosenLanguage.title()) : model, null) : null;
    Provider provider = Provider.of(choice.provider());
    // A provider which no longer exists can't sum it up
    if (provider == null)
      return null;
    // The user chose a provider allowed when the game was submitted, which is reached at its own URI if it no longer is
    URI uri = providers.getOrDefault(provider, provider.uri());
    var chosen = new LanguageModel(provider.api(), uri, choice.model(), null, chosenLanguage != null ? chosenLanguage.title() : language, maxTokens);
    return new SummaryInput(analysis, chosen, choice.credentials());
  }

  private static URI resolve(URI base, String path) {
    String s = base.toString();
    return URI.create(s.endsWith("/") ? s + path : s + "/" + path);
  }

  /// The analysis of a response of the engine service, an analysis or a refusal
  private static Validated<Analysis> analysis(HttpResponse<byte[]> response) {
    if (response.statusCode() != 200 && response.statusCode() != 422)
      return invalid("Status " + response.statusCode());
    if (response.body() == null)
      return invalid("No body");
    try {
      Analysis analysis = DataType.objectMapper.readValue(new String(response.body(), UTF_8), Analysis.class);
      if (response.statusCode() == 422 && analysis.error() == null)
        return invalid("A refusal without an error");
      if (response.statusCode() == 200 && analysis.annotatedPgn() == null)
        return invalid("An analysis without the annotated game");
      return valid(analysis);
    } catch (JacksonException e) {
      return invalid("Not an analysis: " + e.getOriginalMessage());
    }
  }

  private Map<State, List<TransitionModel<?, ?>>> transitions() {
    var transitions = new LinkedHashMap<State, List<TransitionModel<?, ?>>>();
    transitions.put(Begin, List.of(
        onEvent(GameSubmitted).to(States.Analysing)
            .assemble(c -> tuple(c.input(), DispatchContext.of(c), c.log().entityId().toString()))
            .trigger(analyses.requestDispatched()).withReactive(d -> analyses.input(d.t2(), d.t1().pgn())).on(analyses.outbox()).identifiedBy(newEntityId())
            .trigger(GameAccepted).with(d -> d.t1().t3()).on(Request).identifiedBy(entityIdFromSession())
            .output(d -> d.t1().t1().t1())
    ));
    transitions.put(States.Analysing, List.of(
        onEvent(AnalysisReceived).to(States.Analysing)
            .assemble((a, log) -> tuple(a, a.error() == null && summaryInput(a, log) != null))
            .when(d -> d.t1().error() != null).then(
                onEvent(AnalysisRefused).to(States.Refused).severity(Severity.Warning).assembleInput().output(e -> e),
                d -> d.t1().error()
            )
            .when(d -> !d.t2()).then(
                onEvent(GameAnalysedOnly).to(States.Analysed).assembleInput().output(a -> a),
                d -> d.t1()
            )
            .otherwise(analysed(), d -> d.t1()),
        lookedUp(States.Analysing)
    ));
    transitions.put(States.Summarising, List.of(
        onEvent(GameSummarised).to(States.Summarised).assembleInput().output(s -> s),
        lookedUp(States.Summarising)
    ));
    transitions.put(States.Summarised, List.of(lookedUp(States.Summarised)));
    transitions.put(States.Analysed, List.of(lookedUp(States.Analysed)));
    transitions.put(States.Refused, List.of(lookedUp(States.Refused)));
    return transitions;
  }

  /// The game analysed, which is summed up by the model its submission chose, or else by the one configured
  private TransitionModel<Analysis, Analysis> analysed() {
    return onEvent(GameAnalysed).to(States.Summarising)
        .assemble(c -> tuple(summaryInput(c.input(), c.log()), DispatchContext.of(c)))
        .trigger(summaries.requestDispatched()).withReactive(d -> summaries.input(d.t2(), d.t1())).on(summaries.outbox()).identifiedBy(newEntityId())
        .output(d -> d.t1().t1().analysis());
  }

  private static TransitionModel<Void, Void> lookedUp(States state) {
    return onEvent(GameLookedUp).to(state)
        .assemble(c -> report(c.log(), state))
        .trigger(GameReported).with(r -> r).on(Request).identifiedBy(entityIdFromSession())
        .output();
  }

  private static Report report(EventLog log, States state) {
    Analysis analysis = log.lastIfExists(GameAnalysed).or(() -> log.lastIfExists(GameAnalysedOnly)).orElse(null);
    Summary summary = log.lastIfExists(GameSummarised).orElse(null);
    String error = log.lastIfExists(AnalysisRefused).orElse(null);
    String language = log.one(GameSubmitted).language();
    if (analysis == null) {
      var tags = new LinkedHashMap<String, String>();
      try {
        tags.putAll(Pgn.read(log.one(GameSubmitted).pgn()).tags());
      } catch (IllegalArgumentException _) {
        // Submitted games are valid
      }
      return new Report(log.entityId(), state.name(), tags, null, null, null, null, null, new ArrayList<>(), null, null, null, language, error);
    }
    return new Report(
        log.entityId(),
        state.name(),
        analysis.tags(),
        analysis.result(),
        analysis.engine(),
        analysis.depth(),
        analysis.white(),
        analysis.black(),
        analysis.moves(),
        analysis.annotatedPgn(),
        summary != null ? summary.text() : null,
        summary != null ? summary.model() : null,
        language,
        null
    );
  }

}
