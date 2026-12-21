/// The API of kibitzer, which takes the games and answers with their analyses and summaries
@SuppressWarnings("module")
module com.github.thxmasj.kibitzer.api {
  // The inbox of the API is made of the games of the domain
  requires transitive com.github.thxmasj.kibitzer;
  requires com.github.thxmasj.backend.database.mssql;
  requires java.net.http;

  // The diagrams of the README are drawn from the entity types of the API. It is not a dependency, so the compiler would
  // warn that it is not found.
  exports com.github.thxmasj.kibitzer.api to com.github.thxmasj.kibitzer.diagrams;
}
