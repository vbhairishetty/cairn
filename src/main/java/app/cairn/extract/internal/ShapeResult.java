package app.cairn.extract.internal;

import java.util.List;

/** What {@link ShapeCollector} found on one page. No variant carries document text. */
sealed interface ShapeResult {

  /** Every filled or stroked subpath of the page, in drawing order. */
  record Shapes(List<PageShape> shapes) implements ShapeResult {
    public Shapes {
      shapes = List.copyOf(shapes);
    }
  }

  /** The page went over a subpath, point or operator cap. */
  record TooMany() implements ShapeResult {}

  /** The page has a non-zero {@code /Rotate}, which the collector does not handle. */
  record Rotated() implements ShapeResult {}

  /** PDFBox failed while reading the page's drawing operators. */
  record Failed() implements ShapeResult {}
}
