package app.cairn.extract.internal;

import java.util.Locale;

/** The extractor returned cells that break a storage rule. Names the rule, never the text. */
final class InvalidCellsException extends ExtractionException {

  private static final long serialVersionUID = 1L;

  private final CellRule rule;

  InvalidCellsException(CellRule rule) {
    super("extracted cells break a rule: " + rule.name().toLowerCase(Locale.ROOT));
    this.rule = rule;
  }

  CellRule rule() {
    return rule;
  }
}
