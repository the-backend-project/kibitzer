# Kibitzer

Kibitzer takes chess games in the Portable Game Notation (PGN), has [Stockfish](https://stockfishchess.org) analyse and
annotate every move, and then has a language model, run locally or online, comment on the game like a kibitzer: what
each side did well and badly, and what to improve. Its page is a GUI to paste or upload a game, pick one of a player's games on chess.com or Lichess, or find one on Lichess
by its first moves, played on a board, choose the model, the
one of the server or one of Anthropic, OpenAI or Gemini with your own API key, and the language, Norwegian, English or
Polish, which the page is shown in and the game summed up in, and follow the analysis, stepping
through the game on a board that shows each move's evaluation and classification, and the move the engine found best,
beside the list of the moves, each marked with its classification.

It is built on the libraries of [the backend project](https://the-backend-project.github.io/backend/), with the [HTTP inbox](https://the-backend-project.github.io/backend/http-inbox/) and the
[HTTP outbox](https://the-backend-project.github.io/backend/http-outbox/): the analysis and the summary are each a request to another system, sent by an
at-least-once outbox, so a game posted is analysed and summed up even if a process stops or a system is down for a
while.

## Modules

Kibitzer is made of a module for its domain and a module for each of its processes, as the
[apps of the backend project](https://the-backend-project.github.io/backend/apps/#modules-of-an-app) are. Each process is a native image of its own.

```
modules/
  domain/      kibitzer-domain: the games, their analyses and summaries, a library without a main class
  api/         kibitzer-api: native image of the API, the routes of its requests to the games, and the migration
  engine/      kibitzer-engine: native image of the engine service, which analyses the games with Stockfish
  tools/
    diagrams/  kibitzer-diagrams: draws the diagrams below into docs/images, run by bin/draw-diagrams.sh
    deploy/    kibitzer-deploy: the Pulumi program deploying kibitzer to Azure, see Deploying to Azure
```

- **The API**, `kibitzer-api`, with the state machine and its database, takes the games and answers lookups. The
  admin process that creates the schema is its subcommand `migrate`.
- **The engine service**, `kibitzer-engine`, runs where Stockfish is installed and analyses the games it is sent. It is
  stateless, and a backing service of the API, so it can be scaled, or given more CPUs, apart from it. It depends on the
  domain for the analyses it answers with and the PGN it reads, but has no database.

## Model

| Entity | Description |
|---|---|
| `Game` | A game submitted, by `POST /games`, with the model chosen to sum it up, if any. Its transition from `Begin` sends it to the engine service, and the analysis received sends it to the language model. |
| `Analysis` | The requests of the analyses to the engine service, an outbox request `AtLeastOnce`. |
| `Summary` | The requests of the summaries to the language model, an outbox request `AtLeastOnce`. |

| State of a game | Meaning |
|---|---|
| `Analysing` | The game is sent to the engine service, or about to be, and waits for its analysis |
| `Summarising` | The game is analysed, and sent to the language model |
| `Summarised` | The game is analysed and summed up |
| `Analysed` | The game is analysed, and not summed up, as it chose no model and none is configured |
| `Refused` | The engine service refused the game, e.g. for an illegal move, with the warning `Analysis refused` |

An analysis or a summary is sent again, after a backoff, until it is answered or its attempts run out: a day for an
analysis, six hours for a summary. Analysing and summing up a game can be repeated, so a request sent twice, e.g. as
its response was lost, does no harm. A request whose attempts run out, or which is refused for good, e.g. with a
wrong API key, is `Dead`, with the [severity](https://the-backend-project.github.io/backend/monitoring/#severity) `Error`, and its game stays where it was; see
[redispatching](https://the-backend-project.github.io/backend/http-outbox/#redispatching-an-accepted-or-dead-request).

The [state diagram](https://the-backend-project.github.io/backend/diagrams/#state-diagrams-of-entity-types) of a game is drawn from the model by
`bin/draw-diagrams.sh`:

![State diagram of a game: submitted, it is analysed, then summarised, analysed only, without a model, or refused for e.g. an illegal move](docs/images/com.github.thxmasj.kibitzer.Game.svg)

The entity types, with those of the HTTP inbox and outbox, and how they relate through triggers
([full size](docs/images/com.github.thxmasj.kibitzer.er.svg)):

![ER diagram of the games, the requests of the API that submit and look them up, and the outbox requests of the analyses and summaries](docs/images/com.github.thxmasj.kibitzer.er.svg)

## Endpoints

The API:

| Endpoint | Description |
|---|---|
| `GET /` | The page, a GUI to paste or upload a game, pick one from chess.com or Lichess, or find one on Lichess by its first moves on a board, each way in a tab of its own, choose the model and the language, and follow its analysis, with a board to step through the moves, each with its evaluation, classification and best move, and the list of the moves, each marked with its classification. While the database wakes up, a browser is answered with `503 Service Unavailable` and a page saying that kibitzer is starting up instead, see [Limits](#limits). |
| `GET /chess-1.4.0.js` | [chess.js](https://github.com/jhlywa/chess.js), the move generator of the page's board, see [Games of Lichess by their first moves](#games-of-lichess-by-their-first-moves). |
| `GET /models` | The model configured, if any, as `configured`, and the `providers` a user may choose a model of, as JSON. |
| `POST /games` | Takes one game in PGN, of at most 64 KB and 600 half-moves, and answers `202 Accepted` with its id, and where to look it up in `Location`, e.g. `/games/0198...`. The headers `LLM-Provider`, `LLM-Model` and `LLM-API-Key` choose a model of a provider with the user's key, and `Summary-Language` the language of the summary, see [Summaries](#summaries). Text which isn't one game in PGN, or a wrong choice of a model or a language, is answered with `400 Bad Request`. |
| `GET /games/{id}` | The game as JSON: its `status`, as the state above, its `tags`, its `moves` with the evaluation and classification of each, the move and the best one in UCI notation, and the position after it in FEN, the `white` and `black` play, the `annotatedPgn`, and the `summary` in Markdown, as far as they are done, with the `language` its submission chose, if any. |
| `GET /games/{id}/pgn` | The annotated game in PGN, or `409 Conflict` if it isn't analysed. |
| `GET /chess.com/{user}/games` | The `months` the player of chess.com has games in, as `yyyy/mm`, the latest first, as JSON, see [Games of chess.com and Lichess](#games-of-chesscom-and-lichess). |
| `GET /chess.com/{user}/games/{yyyy}/{mm}` | The `games` of standard chess the player played that month, the latest first, as JSON: for each its `url`, `endTime`, `timeClass`, `timeControl`, whether it was `rated`, the `white` and `black` player with their `username`, `rating` and `result`, the `color` of the player, the `opening` and the `pgn`. |
| `GET /lichess/{user}/games` | The latest `games` of standard chess of the player of Lichess, as those of chess.com above, and `until`, the time to ask for the older ones with, if there are any, see [Games of chess.com and Lichess](#games-of-chesscom-and-lichess). |
| `GET /lichess/{user}/games?until={ms}` | The `games` of the player begun before `until`, in milliseconds since 1970, and `until` for the older ones. |
| `GET /lichess/explorer/{db}?play={moves}` | What the opening explorer of Lichess has of the position after the `moves`, in UCI separated by commas, e.g. `e2e4,e7e5`, in the database `lichess` or `masters`, as JSON: the `opening`, with its `eco` and `name`, the games won by `white`, drawn, `draws`, and won by `black`, the next `moves`, each with its `uci`, `san`, results and `averageRating`, and the `games`, each with its `id`, `url`, `date`, `white` and `black` player with their `username`, `title` and `rating`, `result`, whether it is one of the `top` games, and its `timeClass` and whether it was `rated`, or the `event` of a game of masters. See [Games of Lichess by their first moves](#games-of-lichess-by-their-first-moves). |
| `GET /lichess/explorer/{db}/{id}/pgn` | The `pgn` of a game of the opening explorer, as JSON. |
| `GET /health` | Responds `200 OK` as long as the process is able to serve HTTP. It does not involve the database. |

The engine service:

| Endpoint | Description |
|---|---|
| `POST /analyses` | Analyses the game in PGN of the request and answers with the analysis as JSON, `422 Unprocessable Content` with the `error` if it isn't one game or has an illegal move, or `503 Service Unavailable` if it is analysing as many games as it may at once. |
| `GET /health` | Responds `200 OK` as long as the process is able to serve HTTP. |

For example, with kibitzer running as in [Running](#running):

```shell
curl -i --data-binary @game.pgn http://localhost:8080/games
curl -s http://localhost:8080/games/0198... | jq -r .summary
curl -s http://localhost:8080/games/0198.../pgn
curl -i --data-binary @game.pgn -H 'LLM-Provider: anthropic' -H "LLM-API-Key: $ANTHROPIC_API_KEY" http://localhost:8080/games
```

## Analysis

The engine service starts a Stockfish process for each game, and talks to it by the Universal Chess Interface (UCI).
Every position of the game is searched to the same depth, single-threaded unless configured otherwise, so a game is
analysed the same way every time. The legal moves of every position are given by the engine too, so the moves of the
PGN are checked and translated to the engine's notation without a move generator of kibitzer's own. A game may start
from a position of its own, by the tags `SetUp` and `FEN`.

A move is judged by how much it lowers the chance of winning of the side making it, from the evaluation of the
position before it, which is that of the best move, to the evaluation of the position after it. The chance of
winning is calculated from the centipawns as Lichess does, and the moves are classified the same way:

| Classification | Chance of winning lost | In the PGN |
|---|---|---|
| `Best` | None, the engine's best move | |
| `Good` | Less than 5 percentage points | |
| `Inaccuracy` | 5 or more | `?!` |
| `Mistake` | 10 or more | `?` |
| `Blunder` | 15 or more | `??` |

Two more classifications follow [chess.com's description of them](https://support.chess.com/en/articles/8572705-how-are-moves-classified-what-is-a-blunder-or-brilliant-and-etc),
which doesn't give its thresholds, so these are Kibitzer's own, and don't depend on the players' ratings:

| Classification | When | In the PGN |
|---|---|---|
| `Brilliant` | A good piece sacrifice: the best move, or one that loses at most 2 percentage points; the chance of winning after it at least 50 percent; the material of the side making it at least 2 pawns less than before it, both after the opponent's best reply and after its own next move in the engine's line, which a trade or a recapture doesn't make it; and the chance of winning after the best other move, which the engine searches for such a move only, less than 90 percent | `!!` and the comment `Brilliant.` |
| `Miss` | A failure to make use of the opponent's mistake or blunder: the best move had a chance of winning of 70 percent or more, and the move leaves less, and lowers it by 5 percentage points or more. A blunder that leaves less than 30 percent stays a blunder. | No symbol, which PGN has none for, but the comment `Miss.` and the best move as a variation |

Analyses made before these were added keep their classifications.

Every move of the annotated game has the evaluation after it in a comment, e.g. `{ [%eval 0.35] }` or
`{ [%eval #-3] }` in pawns from white's side, which chess GUIs and Lichess show as a graph, and every inaccuracy,
mistake, miss and blunder the best move as a variation. The tag `Annotator` tells the engine and depth. For each side the
analysis has the number of inaccuracies, mistakes, misses, blunders and brilliant moves, the average centipawn loss, and the accuracy, the mean
of the accuracy of the moves as Lichess calculates it.

The page marks every move in its list of the moves with the colour of its classification and, for a brilliant move,
an inaccuracy, a mistake, a miss or a blunder, its symbol, `✕` for a miss, and counts the moves of each classification below the list. An analysis made before
the moves had their positions has the list without the board.

The engine image has Stockfish 19, the latest release, as the universal Linux executable of the release, which
chooses the fastest code the CPU supports when it starts. It is downloaded when the image is built and verified by the
SHA-256 digest GitHub gives of the release asset. Locally, the engine service uses `stockfish` on the path, e.g. from
`brew install stockfish`, or `STOCKFISH_PATH`.

## Games of chess.com and Lichess

The page offers three ways of finding the game to analyse, each in a tab of its own, and shows the one chosen, which
it remembers in the browser: selecting a player's game on chess.com or Lichess, finding a game on Lichess by its first
moves, or pasting or uploading a PGN. Below the tabs it says which game is to be analysed, by its players and date,
whichever tab it was found in.

Rather than pasting a game, a user may pick one of the games of a player of chess.com or Lichess, by the site and the
player's user name, on the page. The API reads them, so that the page talks only to the API, and nothing of it is
stored:

- from the [published data](https://support.chess.com/en/articles/9650547-published-data-api) of chess.com, which
  needs no login, a month at a time, as chess.com publishes them. The page shows the latest month, and the months before
  it until it has at least 30 games.
- from the [export of the games of a user](https://lichess.org/api#tag/Games/operation/apiGamesUser) of Lichess, which
  needs no login either, 50 games at a time, the latest first, which Lichess sends in some 2 seconds.

The page shows the date, the players and their ratings, the result for the player, the time control and the opening of
each game, the games of Lichess as those of chess.com, and fetches older ones on request. It filters the games fetched by opponent, opening or date, time control and result, and a game picked is
put in the form, to be analysed as one pasted. Variants such as Chess960 are left out, as the engine service
analyses standard chess only.

chess.com refuses a client that doesn't say who it is, as curl with its default `User-Agent`, so the API sends one of
its own to both sites, `kibitzer (+https://github.com/the-backend-project/kibitzer)`, and asks for one month or page at
a time. Lichess asks its clients to make one request at a time, and answers `429 Too Many Requests` for a minute to one
that makes too many. A user name the site doesn't have is answered with `404 Not Found`, and the site failing or
refusing, Lichess's `429` included, with `502 Bad Gateway`, each with the `error`.

### Games of Lichess by their first moves

A user may also find a game on Lichess by its first moves, played on the board of the page, from the starting position,
among the rated games played on Lichess or the games of masters over the board. The API asks the
[opening explorer](https://lichess.org/api#tag/Opening-Explorer) of Lichess, at `https://explorer.lichess.org`, which
answers with the opening of the position, how the games that reach it ended, the moves played from it, and some of its
games: of the games on Lichess the top games, of the best players, and the latest, up to four of each, and of the
games of masters the top 15. A game picked is exported from Lichess, or a game of masters from the explorer, and put
in the form, to be analysed as one pasted. A next move of the position plays it on the board and searches again.

The games begin with the moves in the order they are played, as the explorer finds a position by them; it also counts
the games that reach the position by other moves. The explorer takes the token of a Lichess account, which the API
sends with every request, so a user needs none: `LICHESS_TOKEN`, a personal token made at
[lichess.org/account/oauth/token](https://lichess.org/account/oauth/token), with no scopes. Without it, the search is
answered with `503 Service Unavailable`. Moves that aren't UCI are answered with `400 Bad Request` without asking
Lichess, and moves Lichess finds illegal with `400 Bad Request` too; a wrong token, Lichess limiting the requests or
failing, with `502 Bad Gateway`, each with the `error`.

The board plays only legal moves, by [chess.js](https://github.com/jhlywa/chess.js) 1.4.0, under the BSD 2-clause
license, which the API serves, as the page loads nothing but from the API. It is the file `dist/esm/chess.js` of the
package on npm, whose SHA-256 is `76c7c34f0e2e9ab076521a5d6fe786a9cce537bb1b6f29d32a9c9970b5b232d2`, kept in
`modules/api/src/main/resources/com/github/thxmasj/kibitzer/api` with its license, which `PageTest` checks the file
against. A new version is put there under a path of its own, `chess-<version>.js`, and its SHA-256 recorded in `Page`,
here and in `build.yml`.

The boards draw their pieces with the set `cburnett` by Colin M.L. Burnett, which Lichess and Wikipedia use too, from
[Wikimedia Commons](https://commons.wikimedia.org/wiki/Category:SVG_chess_pieces), under the BSD license (it is also
under the GPL and the GFDL), inlined as SVG in the page's style. The squares, the move played highlighted, the
coordinates in the squares and the classification marked on the square moved to and in the list of the moves follow
the look of the big chess sites.

## Summaries

Once a game is analysed, the language model is asked to sum it up for the players, with an overview, what went well,
what went wrong and what to improve, from the analysis: the tags, the play of each side, the brilliant moves, the
inaccuracies, mistakes, misses and blunders with the best moves, and the annotated game. The summary is in Markdown, in the language the user chose,
or else in the language configured, `SUMMARY_LANGUAGE`, its section headings too: the model is given the headings in
each language that can be chosen, and asked to translate the English ones into any other language configured.

A user chooses the language on the page, which is shown in it too, Norwegian by default, or by the header
`Summary-Language` of `POST /games` with its code:

| `Summary-Language` | Language |
|---|---|
| `no` | Norwegian |
| `en` | English |
| `pl` | Polish |

A summary stays in the language it was written in. A game looked up has the code of the language its submission chose
in `language`, and when another language is chosen on the page with the game shown, the page says which language the
summary is in and that submitting the game again gives it in the language chosen.

Two APIs are supported, by `LLM_API`:

| `LLM_API` | API | For |
|---|---|---|
| `anthropic` | The Messages API of Anthropic | Claude, online. The model defaults to `claude-opus-5-5`. |
| `openai` | The Chat Completions API | Models run locally, by e.g. [Ollama](https://ollama.com), llama.cpp, LM Studio or vLLM, and providers online that offer the API |

The requests are stored in the event log, as every outbox request is, and an at-least-once request can't be
[masked](https://the-backend-project.github.io/backend/http-outbox/#masking), so the API key isn't in them: the HTTP client of the outbox adds it as each request is
sent, as `x-api-key` for Anthropic and `Authorization: Bearer` for the Chat Completions API. A request to a model that
offers them asks for the server-side fallbacks of the Messages API, so that a request the model declines is run again on
another model in the same call; a summary still declined says so. The reasoning a local model may give in `<think>`
tags is left out of the summary.

Without `LLM_API`, the games are analysed and not summed up, unless the user chooses a model.

### Models of the users

A user may choose a model of a provider online, with an API key of their own, on the page or by the headers of
`POST /games`, rather than the model configured:

| `LLM-Provider` | Provider | `LLM-Model` |
|---|---|---|
| `anthropic` | The Messages API of Anthropic, with an API key of Anthropic | Optional, `claude-opus-5-5` by default |
| `openai` | The Chat Completions API of OpenAI | Required |
| `gemini` | The [OpenAI compatible API](https://ai.google.dev/gemini-api/docs/openai) of Gemini, with a key of Google AI Studio | Required |

The key is sent in `LLM-API-Key`. Each provider is reached at its own URI, which the user can't change, so a key is only
sent to the provider it is for, and the key configured, `LLM_API_KEY`, is never sent with a model of a user. An
API key is billed by the provider; the subscriptions of Claude and Google AI, for their own apps, can't be used by
other apps such as kibitzer.

The key is masked in the request stored in the event log, as the HTTP inbox masks credentials, and the game and the
request of its summary have it only sealed: encrypted with AES-256-GCM by the key `CREDENTIALS_KEY`. The HTTP client of
the outbox opens it as it sends the request, and adds it as the provider wants it. Without `CREDENTIALS_KEY`, the API
seals the keys with a random key of its own, which is lost when it stops, so a summary not sent by then fails, and is
`Dead` once its attempts run out. `USER_LLM_PROVIDERS` limits the providers a user may choose, or, as `none`, lets
them choose none.

## Building

Requires Java 25 and Maven 3.9 or later. The [backend libraries](https://the-backend-project.github.io/backend/), and
[deploy-azure](https://github.com/the-backend-project/deploy-azure), which the deployment is built on, are published
to GitHub Packages, which takes a token also for a public package: a personal access token (classic) with the scope
`read:packages`, in `~/.m2/settings.xml` for the repositories `github` and `github-deploy-azure`:

```xml
<settings>
  <servers>
    <server>
      <id>github</id>
      <username>your GitHub username</username>
      <password>the token</password>
    </server>
    <server>
      <id>github-deploy-azure</id>
      <username>your GitHub username</username>
      <password>the token</password>
    </server>
  </servers>
</settings>
```

Then:

```shell
mvn verify
```

The tests of the API run it against SQL Server on port 11433, which `bin/start-mssql.sh` starts, with stubs of the
engine service and of a local language model. `AnalyserTest` analyses games with Stockfish, if it is installed, as
`stockfish` on the path, e.g. from `brew install stockfish`, or at `STOCKFISH_PATH`, and is skipped otherwise.

Every artifact Maven resolves is verified against the SHA-256 checksums in `.mvn/checksums/checksums.sha256`. After
adding or upgrading a dependency or plugin, record them as
[the backend project does](https://github.com/the-backend-project/backend/blob/main/CONTRIBUTING.md#dependency-checksums).

## Running

Requires Docker (or Podman) with Compose. The images are built from the jars that Maven builds, so build them first,
then from the repository root:

```shell
mvn package -DskipTests
docker compose up --build
```

Compose starts a SQL Server database, provisions a database and login for kibitzer, runs the schema migration as a
one-off process, and starts the engine service and the API, on [http://localhost:8080](http://localhost:8080), whose
page takes the games. Without more, the games are analysed but not summed up, unless the user chooses a model with a
key of their own. To sum them up with Claude:

```shell
export LLM_API=anthropic LLM_API_KEY=...
docker compose up --build
```

or with a model run locally by Ollama on the host, which Docker Desktop and Podman reach as `host.docker.internal`
(with Docker Engine on Linux, use the address of the `docker0` bridge, e.g. `172.17.0.1`, and let Ollama listen on it):

```shell
ollama pull qwen3:14b
export LLM_API=openai LLM_URL=http://host.docker.internal:11434/v1 LLM_MODEL=qwen3:14b
docker compose up --build
```

The images can also be built alone, from the repository root, after `mvn package`:

```shell
docker build -f modules/api/Dockerfile -t kibitzer-api .
docker build -f modules/engine/Dockerfile -t kibitzer-engine .
```

`--build-arg NATIVE_IMAGE_OPTS=-Ob` builds a less optimized image quicker.

Or take the images of a release (see [Releasing](#releasing)), e.g.
`docker pull ghcr.io/the-backend-project/kibitzer-api:0.1.0`.

### Configuration

The API is configured by environment variables, those of the database as for the
[hello world demo](https://the-backend-project.github.io/backend/hello-world/#configuration), with `DATABASE_SCHEMA` defaulting to `kibitzer`, and:

| Variable | Default | Description |
|---|---|---|
| `PORT` | `8080` | Port to serve HTTP on |
| `ENGINE_URL` | | Base URI of the engine service, e.g. `http://engine:8080` |
| `ENGINE_KEY` | | The key of the engine service, if it has one, sent with every game as `Authorization: Bearer <key>` |
| `ANALYSIS_TIMEOUT_SECONDS` | `600` | The longest an analysis may take, after which it is sent again |
| `LLM_API` | | `anthropic` or `openai`, see [Summaries](#summaries), or none for no summaries |
| `LLM_URL` | `https://api.anthropic.com` for `anthropic` | Base URI of the API, e.g. `http://localhost:11434/v1` for Ollama |
| `LLM_MODEL` | `claude-opus-5-5` for `anthropic` | The model |
| `LLM_API_KEY` | | The API key, required for `anthropic` |
| `LLM_MAX_TOKENS` | `16000` | The most tokens of a summary |
| `SUMMARY_LANGUAGE` | `Norwegian` | The language of the summaries of the games which choose none by `Summary-Language`, e.g. `English` |
| `SUMMARY_TIMEOUT_SECONDS` | `300` | The longest a summary may take, after which it is requested again |
| `USER_LLM_PROVIDERS` | `anthropic,openai,gemini` | The providers a user may choose a model of with a key of their own, or `none`, see [Models of the users](#models-of-the-users) |
| `CHESS_COM_URL` | `https://api.chess.com/pub` | Base URI of the published data of chess.com, which the games to pick are read from, see [Games of chess.com and Lichess](#games-of-chesscom-and-lichess) |
| `LICHESS_URL` | `https://lichess.org` | Base URI of Lichess, which the games to pick are read from too |
| `LICHESS_EXPLORER_URL` | `https://explorer.lichess.org` | Base URI of the opening explorer of Lichess, which the games are found by their first moves in, see [Games of Lichess by their first moves](#games-of-lichess-by-their-first-moves) |
| `LICHESS_TOKEN` | | The token of a Lichess account, which the opening explorer is asked with, or none to leave the search out |
| `CREDENTIALS_KEY` | A random key | The key the API keys of the users are sealed with, 32 bytes base64 encoded, e.g. from `openssl rand -base64 32`. The same for every process of the API, and kept secret. |

The engine service is configured by:

| Variable | Default | Description |
|---|---|---|
| `PORT` | `8080` | Port to serve HTTP on |
| `STOCKFISH_PATH` | `stockfish` | The executable of Stockfish, `/stockfish` in the image |
| `ENGINE_DEPTH` | `18` | The depth every position is searched to |
| `ENGINE_THREADS` | `1` | The threads of each engine. More than one makes an analysis faster, but not repeatable. |
| `ENGINE_HASH_MB` | `64` | The size of the hash table of each engine, in megabytes |
| `ENGINE_CONCURRENCY` | `1` | How many games are analysed at once, each by an engine of its own |
| `ENGINE_TIMEOUT_SECONDS` | `540` | The longest an analysis may take, after which its engine is stopped |
| `ENGINE_KEY` | | A key, e.g. from `openssl rand -hex 32`, which the requests to analyse a game must have, as `Authorization: Bearer <key>`, or none to analyse the games of anyone who reaches the service. The same as the API's. |

The migrate admin process, `kibitzer-api migrate`, reads the variables of the database only.

## Releasing

A release publishes the images of the processes to the GitHub Container Registry, so that a deployment, e.g. to Azure
Functions or Azure Container Apps, takes an image built by CI for a known version instead of building one. A release is
made for each pull request merged that changes what kibitzer runs, see
[Deploying each merged pull request](#deploying-each-merged-pull-request), or by someone who can write to the
repository, from `main` once its build has passed, by creating a GitHub release whose tag is the version, without a `v`.
The workflow `release.yml` then publishes the images with the reusable workflow `publish.yml` of
[the-backend-project/agents](https://github.com/the-backend-project/agents#publishing-a-release), which sets the
version of the modules to the tag, builds the jars, and builds each image for `linux/amd64`, without quick build mode,
labelled with the repository and the version, and pushes it with the tool of
[publish](https://github.com/the-backend-project/publish):

| Image | Built from |
|---|---|
| `ghcr.io/the-backend-project/kibitzer-api:<version>` | `modules/api/Dockerfile` |
| `ghcr.io/the-backend-project/kibitzer-engine:<version>` | `modules/engine/Dockerfile` |

The images are built in parallel, one job each, and the summary of the release's run lists the digest of each image,
by which a deployment pins the image it runs, as a tag can be pushed again. A push which ghcr.io denies is tried again
up to three times, 30, 60 and 90 seconds later, as it denies the first push of a new package while it sets the package
up, and so is a request that fails otherwise in a way that passes. If an image still fails to build or push, re-run the failed jobs of the run, which build and push only their images. A package on ghcr.io is private when it is first
pushed, and the workflow's token can't change that, so after the first release an owner of the organization makes both
packages public, under Package settings, Danger Zone, Change visibility, as for the images of the backend project.
Once both images are published, `release.yml` deploys the release to Azure, as in
[Deploying a release](#deploying-a-release).

### Deploying each merged pull request

A pull request merged into `main` is released and deployed if it changes what kibitzer runs, as its title says. The pull
requests are squash-merged with their titles as the commits' titles, which are
[Conventional Commits](https://www.conventionalcommits.org/en/v1.0.0/), such as `feat: Pick games from chess.com on the
page`, and the workflow [Check the title](.github/workflows/check-title.yml) checks the title of a pull request:

| Type | Released and deployed | Version |
|---|---|---|
| `feat` | Yes | The next minor version |
| `fix`, `perf`, `revert` | Yes | The next patch version |
| `docs`, `test`, `ci`, `build`, `refactor`, `style`, `chore` | No | |
| A title without one of the types | No, and the run warns of it | |

A breaking change, marked by `!` after the type, as in `feat!: ...`, raises the minor version below 1.0.0, and the major
version after it. Once the build of `main` passes, the workflow
[`release-merged.yml`](.github/workflows/release-merged.yml) creates the release on the commit, with the reusable
workflow `release-app.yml` of the agents repository, if the commits since the last release call for it, and the
release starts `release.yml`, which publishes the images and deploys them. So two pull requests merged one after the
other are released in order, and a `docs:` pull request merged after a `fix:` one releases the fix, once the build of
the `docs:` commit passes. The release is created with a token of the organization's GitHub App, as one created with
the workflow's own token wouldn't start `release.yml`, so the repository needs the variable `SYNC_APP_CLIENT_ID` and the
secret `SYNC_APP_PRIVATE_KEY`; see
[Deploying each merged pull request](https://github.com/the-backend-project/agents#deploying-each-merged-pull-request)
in the agents repository.

## Deploying to Azure

The images of a release (see [Releasing](#releasing)) are deployed to Azure by the Pulumi program in
`modules/tools/deploy`, built on the components of [deploy-azure](https://github.com/the-backend-project/deploy-azure),
which deploys both processes in one stack:

- **The API** on Azure Functions, on the Flex Consumption plan, with a serverless Azure SQL database, as the apps of
  the backend project are, and its migrate admin process.
- **The engine service** on [Azure Container Apps](https://github.com/the-backend-project/deploy-azure#container-apps),
  without a database. Flex Consumption doesn't run images, but runs the image's entry point outside a container, where
  Stockfish, which the engine service starts, would get the host's loader and C library. Container Apps runs the image
  as it is, and gives a replica up to 4 vCPUs, where an instance of Flex Consumption has 1 or 2.

The API is given the engine service's URL as an output of the program, and both the key of the engine service.

![The deployment to Azure](docs/images/deployment.svg)

`bin/draw-diagrams.sh` draws the diagram from the program, under Pulumi's mocks, so it shows what the program deploys.

### Deploying a release

Each release is deployed by `release.yml` once its images are published (see [Releasing](#releasing)), and an earlier
release can be deployed again by hand, with the workflow [`deploy.yml`](.github/workflows/deploy.yml), started under
Actions with the tag of a release, or none for the latest. Both deploy the stack `kibitzer` with the reusable workflow
[`deploy-azure.yml`](https://github.com/the-backend-project/agents/blob/main/.github/workflows/deploy-azure.yml) of the
agents repository. It sets `release` to the tag, builds the program, logs in to Azure with OpenID Connect, runs
`pulumi up` with the committed configuration, [`Pulumi.kibitzer.yaml`](modules/tools/deploy/Pulumi.kibitzer.yaml), and
then
[`bin/check-azure.sh`](bin/check-azure.sh), which posts a game to the API and waits until it is analysed, and summed
up if a model is configured, checks that the engine service answers `401` to a game without its key, and that the API
reads the games of a player of chess.com and of Lichess from Azure, since chess.com is behind Cloudflare, which
refuses some clients. The packages must be public, as Container Apps pulls the image without a login (see [Releasing](#releasing)).

The program finds the images of the release itself, with
[`Release`](https://github.com/the-backend-project/deploy-azure#deploying-a-release) of deploy-azure: the packages
`kibitzer-api` and `kibitzer-engine` in the registry of `registry`, such as `ghcr.io/the-backend-project`, at the tag
in `release`, or, when it is empty, at the highest version tag, `MAJOR.MINOR.PATCH`, that both have, so that a release
whose images weren't both published is skipped. Each is pinned by its digest. So `pulumi up` deploys the same images on any machine as in the workflow, without
being given digests. `apiImage` or `engineImage`, when set, is deployed instead, such as an image that isn't of a
release. The stack outputs `release`, `apiImage` and `engineImage` say what was deployed.

The GitHub environment `azure` it deploys from, with the Pulumi state in Blob Storage and the key in Key Vault which
encrypts the secrets of the configuration, is set up once by `bin/bootstrap-github.sh` of deploy-azure, as an Owner of
the subscription and an admin of this repository, from a checkout of deploy-azure (see
[Deploying from GitHub Actions](https://github.com/the-backend-project/deploy-azure#deploying-from-github-actions)):

```shell
bin/bootstrap-github.sh the-backend-project/kibitzer azure swedencentral
```

Then, from this repository, add the keys of the stack to `Pulumi.kibitzer.yaml`, and commit it, with the backend and
the key in the environment's variables, which `gh variable list --env azure` lists:

```shell
az login
export PULUMI_BACKEND_URL='azblob://pulumi-state?storage_account=<account>'
export PULUMI_SECRETS_PROVIDER='azurekeyvault://<vault>.vault.azure.net/keys/pulumi'
export LLM_API_KEY=<key of Anthropic's API>
export LICHESS_TOKEN=<token of a Lichess account>
bin/configure-azure.sh kibitzer
git add modules/tools/deploy/Pulumi.kibitzer.yaml
```

[`bin/configure-azure.sh`](bin/configure-azure.sh) creates the stack with the secrets provider, if it doesn't exist,
and sets the region, `swedencentral` unless given after the stack, and those settings the stack doesn't have yet:
`registry`, from `REGISTRY` or else `ghcr.io/the-backend-project`, `engineKey` and `credentialsKey`, made with `openssl rand`, `llmApi` from `LLM_API`, and `llmApiKey`, from
`LLM_API_KEY` or asked for, if `llmApi` is set, and `lichessToken` from `LICHESS_TOKEN`, if it is given. `ConfigurationTest` fails the build while `Pulumi.kibitzer.yaml` lacks a key that `Pulumi.yaml`
requires.

### A stack of your own

To deploy a stack from your own machine, follow the
[requirements](https://github.com/the-backend-project/deploy-azure#requirements) of deploy-azure, choose a
[region](https://github.com/the-backend-project/deploy-azure#regions) with both Flex Consumption and Container Apps,
or one for the engine service of its own with `engineLocation`, and build the program, configure a stack, here with
Claude for the summaries, and deploy it, from the repository root:

```shell
mvn package -pl :kibitzer-deploy -am -DskipTests
LLM_API=anthropic LLM_API_KEY=<key> bin/configure-azure.sh <stack> [region]
pulumi --cwd modules/tools/deploy --stack <stack> up
bin/check-azure.sh <stack>
```

which deploys the latest release, or the one set with `pulumi config set release <tag>`. `pulumi stack output url` is
then the address of the page. Without `PULUMI_SECRETS_PROVIDER`, the secrets are encrypted by Pulumi's default
provider. These are the settings of the stack, all but the keys optional:

| Setting | Default | Description |
|---|---|---|
| `release` | the latest | The tag of the release whose images are deployed, which `deploy.yml` sets. By default the highest version tag that both packages have. |
| `registry` | None: it must be set | The registry of the packages of the releases, with its host, `ghcr.io/the-backend-project`, which `bin/configure-azure.sh` sets. deploy-azure refuses one without a host, as `the-backend-project`. |
| `apiImage`, `engineImage` | the release's | An image of the API or the engine service to deploy instead of the release's, such as one that isn't of a release |
| `engineKey` | | The key of the engine service, `ENGINE_KEY` of both processes. Secret. |
| `credentialsKey` | | `CREDENTIALS_KEY` of the API, which the users' API keys are sealed with. Secret. |
| `llmApi` | none | `LLM_API` of the API, `anthropic` or `openai`, or none for no summaries. `anthropic` in the stack `kibitzer`. |
| `llmModel` | the API's | `LLM_MODEL` of the API |
| `llmApiKey` | none | `LLM_API_KEY` of the API, required for `anthropic`. Secret. |
| `lichessToken` | none | `LICHESS_TOKEN` of the API, which the games of Lichess are searched by their first moves with, set with `pulumi config set --secret lichessToken`. Secret. |
| `engineCpu` | `2` | vCPUs of each replica of the engine service, from 1 to 4, which analyses as many games at once, `ENGINE_CONCURRENCY` |
| `engineLocation` | the stack's | The region of the engine service, such as `uksouth`, for a stack whose region has no capacity for Container Apps (see [The region of the engine service](#the-region-of-the-engine-service)). `uksouth` in the stack `kibitzer`. |
| `engineMaximumReplicaCount` | `2` | The most replicas of the engine service |
| `apiMaximumInstanceCount` | `10` | The most instances of the API |
| `apiEnvironment`, `engineEnvironment` | none | More environment variables of each process, which override the program's, e.g. `ENGINE_DEPTH`, set with `pulumi config set --path engineEnvironment.ENGINE_DEPTH 16` |
| `databaseUseFreeLimit` | `true` | Whether the database uses the free Azure SQL Database offer, of which a subscription has ten. Set only when the database is created. |
| `alertEmails` | none | Who is notified of the alerts on events of severity warning, error and critical |
| `deployerIp` | looked up | The address of the deploying machine, the only one let through to the function apps provisioning the database and running the migrate admin process |

The migrate admin process is the API's `migrate`, which gets the environment variables but not the secrets, so it
reads the variables of the database only.

### The region of the engine service

Azure has had no capacity for new Container Apps environments in `swedencentral`, the region of the stack `kibitzer`:
creating the engine service's environment there failed with `ManagedEnvironmentCapacityHeavyUsageError`, or hung while
updating. So the stack sets `engineLocation` to `uksouth`, a region with that capacity, and deploy-azure puts the
engine service's resources there, while the API, its database and the rest of the stack stay in `swedencentral` (see
[Container Apps](https://github.com/the-backend-project/deploy-azure#container-apps) of deploy-azure). A game then
crosses regions twice, from the API to the engine service and back, which adds some tens of milliseconds to an
analysis that takes minutes.

Changing `engineLocation` replaces the engine service's resources, which changes its URL, and the next `pulumi up`
gives the API the new one. Should deleting the resources left in the old region hang, delete them in Azure, the
resource group whose name starts with `kibitzer-engine` there, and run `pulumi refresh` for the stack.

### Limits

These are what the program's settings are for, and what still limits a deployment:

- **The time of an analysis.** The ingress of Container Apps ends a request after 240 seconds, and an analysis is one
  request to the engine service. So the engine stops an analysis after 220 seconds, `ENGINE_TIMEOUT_SECONDS`, and the
  API sends it again after 240, `ANALYSIS_TIMEOUT_SECONDS`, instead of the defaults, which allow ten minutes. A game
  which takes longer fails every time, until the outbox gives up after a day. Check how long a long game takes at depth
  18 after deploying, and lower `ENGINE_DEPTH` in `engineEnvironment` if it is too long. More `ENGINE_THREADS` and
  `engineCpu` make an analysis faster, but not repeatable.
- **Concurrency.** A replica with 2 vCPUs analyses two games at once, each with an engine of one thread, and answers
  `503` to the next, which the API sends again after its backoff. Container Apps adds a replica for every 10 requests
  under way, which a replica answering `503` at once seldom reaches, so the games are mostly analysed by one replica.
  `engineMaximumReplicaCount` bounds what a flood of games can cost.
- **The engine service is public,** as Container Apps gives it an external address. `engineKey`, which both processes
  get, lets only the API have games analysed by it.
- **Scale to zero.** Both processes scale to zero. The outbox sends the analyses and summaries in the background,
  which only runs while an instance of the API runs: the page asks for the game until it is summed up, which keeps the
  API running, but a game posted by a client which doesn't ask may wait for the next request to the API. This is
  accepted: deploy-azure has no always ready instances, which would be billed all the time. The first request after
  the engine service has scaled to zero waits for a replica to start.
- **The database pauses.** The serverless database pauses after a time without connections, and takes about a minute
  to resume. The API doesn't wait for it: it listens at once, or after 3 seconds if the database hasn't answered by
  then, with the pool of the backend libraries which
  [starts without waiting for the database](https://the-backend-project.github.io/backend/databases/#starting-without-waiting-for-the-database).
  Until the database answers, a browser opening the page, a `GET /` accepting `text/html`, gets
  `503 Service Unavailable` with a page saying that kibitzer is starting up, and about how many seconds are left, in
  the language the user chose on the page, which reloads itself every 5 seconds until the database has answered
  ([wake-up page](https://the-backend-project.github.io/backend/http/#answering-while-the-database-wakes-up)). The
  other requests that need no database, such as `/health`, `/models` and the games of chess.com and Lichess, are
  answered as usual, and those that do wait for it, or fail, meanwhile.

## Gaps

- **No backoffice.** Unlike the apps of the backend project, it has no [backoffice](https://the-backend-project.github.io/backend/backoffice/) of its own yet.
  `Games.model()` gives its entity types for one.
- **SQL Server only.** Like the hello world demo, kibitzer is configured for SQL Server.
- **No lists of games.** A game is looked up by its id only, which only the client posting it is told. There are no
  users, and no authorization: anyone who can reach the app can post games, have them summed up by the model
  configured, and look them up by their ids.
- **The key of the credentials can't be rotated.** The keys of the users sealed with a `CREDENTIALS_KEY` are opened
  with it only, so a summary not yet sent when it changes fails. A user's key stays sealed in the event log after the
  summary, as events aren't deleted.
- **No sign-in with a provider.** A user gives an API key: the providers don't let other apps use the subscriptions of
  their own apps, by OAuth or otherwise.
- **The time of the analysis is not bounded by the game.** A long game at a high depth can take minutes, which the
  timeouts must allow for. On Azure, a request ends after 240 seconds, so a longer analysis fails (see
  [Deploying to Azure](#deploying-to-azure)): it would have to be answered at once, and its result asked for later.
  The engine service answers `503` when it is busy, which the outbox sends again after the backoff, rather than
  queueing the games.
- **A low depth misjudges deep combinations.** A move is judged by the evaluations of the positions before and after
  it, each searched to the same depth, so a sacrifice whose point lies beyond the depth can be taken for a blunder,
  e.g. Morphy's `15. Bxd7+` in the Opera Game at depth 10. The default depth, 18, finds most of them.
- **Unknown games are bad requests.** A lookup of a game which doesn't exist is answered with `400 Bad Request`, as
  the HTTP inbox answers a request for an entity which doesn't exist, where `404 Not Found` would be expected.
- **Some PGN is not read.** Several tags on one line, and the moves of the variations, are not read: the variations
  are skipped, and only the main line is analysed.
