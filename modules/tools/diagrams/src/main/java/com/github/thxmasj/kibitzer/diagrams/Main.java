package com.github.thxmasj.kibitzer.diagrams;

import com.github.thxmasj.backend.core.EntityType;
import com.github.thxmasj.backend.diagram.EntityRelationshipDiagramFormatter;
import com.github.thxmasj.backend.diagram.StateDiagramFormatter;
import com.github.thxmasj.kibitzer.Games;
import com.github.thxmasj.kibitzer.api.Api;
import java.io.File;
import java.io.IOException;

/// Draws the diagrams of the README into `docs/images`: the state diagram of a game, and the ER diagram of the entity
/// types of the API. Run from the repository root.
public final class Main {

  private static final String directory = "docs/images/";

  private Main() {}

  public static void main(String[] args) throws IOException {
    // With a language model, so that the diagram has every state
    var games = Games.model();
    stateDiagram("com.github.thxmasj.kibitzer.Game", games.entityType());
    System.out.println(new EntityRelationshipDiagramFormatter("com.github.thxmasj.kibitzer", Api.inbox(games).entityTypes())
        .compact()
        .formatToImage(directory));
  }

  /// Named after the package of the app, as an entity type created with `EntityType.of` would be named after the
  /// package of the core library
  private static void stateDiagram(String fileName, EntityType entityType) throws IOException {
    System.out.println(new StateDiagramFormatter(entityType).formatToImage(new File(directory, fileName + ".svg")));
  }

}
