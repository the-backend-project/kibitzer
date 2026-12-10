/// The games, their analyses by the engine and their summaries by a language model
module com.github.thxmasj.kibitzer {
  // The games answer the requests that submit and look them up on the requests of the inbox
  requires transitive com.github.thxmasj.backend.http.inbox;
  // A game is analysed by the engine service and summed up by a language model by outbox requests
  requires transitive com.github.thxmasj.backend.http.outbox;

  // Exported to every module: the API is built on the domain, the engine service answers with its analyses, and Jackson
  // reads the data of its events
  exports com.github.thxmasj.kibitzer;
}
