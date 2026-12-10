/// The engine service of kibitzer, which analyses the games with Stockfish
module com.github.thxmasj.kibitzer.engine {
  // The analyses it answers with, and the games in PGN it reads
  requires com.github.thxmasj.kibitzer;
  requires reactor.netty.http;
  requires io.netty.codec.http;
}
