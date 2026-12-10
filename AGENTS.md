# Conventions for coding agents

Kibitzer is built on the libraries of [the backend project](https://github.com/the-backend-project/backend) and follows
its conventions, in its [AGENTS.md](https://github.com/the-backend-project/backend/blob/main/AGENTS.md), where they
apply here. In particular:

- Target Java 25, and don't use language features or APIs newer than Java 25.
- Follow the rules in [Modules](https://the-backend-project.github.io/backend/modules/): each layer speaks its own
  concepts, everything is as private as its users allow, and there are no dependency cycles. The domain is in
  `domain`, and each process, the API and the engine service, in a module of its own that depends on it.
- Run `mvn verify` before opening a pull request. The tests of the API need SQL Server on port 11433
  (`bin/start-mssql.sh`). In a Docker sandbox the database runs on the host: don't start one, ask the user to if the
  tests can't connect.
- After adding or upgrading a dependency or plugin, record the checksums and sort `.mvn/checksums/checksums.sha256`
  with `LC_ALL=C sort`, as the backend project does.
- After changing the entity types, draw the diagrams again with `bin/draw-diagrams.sh`, and look at them before
  committing them.
- Keep the README in line with the change, in the same pull request.
- Don't add `Co-Authored-By` trailers for coding agents to commit messages.
- Pass the text of an issue, pull request or comment to `gh` with `--body-file`, never with `--body`.
