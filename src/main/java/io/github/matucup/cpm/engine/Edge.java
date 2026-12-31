package io.github.matucup.cpm.engine;

import io.github.matucup.cpm.model.Link;
import io.github.matucup.cpm.model.Task;

/** Link yang berlaku pada sebuah task, langsung atau diwarisi dari summary induknya. */
final class Edge {
  final Link link;
  /** Summary pemilik link, atau null bila link langsung. */
  final Task via;
  /** False bila link tidak lagi memengaruhi successor (mis. successor sudah mulai). */
  boolean live;

  Edge(Link link, Task via) {
    this.link = link;
    this.via = via;
  }
}
