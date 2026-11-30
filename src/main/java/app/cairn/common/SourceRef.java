package app.cairn.common;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Where a number shown to a user came from: a document cell, a value the user entered, a labeled
 * assumption, or a computation over other sources.
 */
public sealed interface SourceRef {

  /**
   * A value read from an extracted document cell.
   *
   * @param rawCellId the id of the {@code raw_cell} row
   */
  record DocumentCell(UUID rawCellId) implements SourceRef {

    /** Checks that the cell id is present. */
    public DocumentCell {
      Objects.requireNonNull(rawCellId, "rawCellId must not be null");
    }
  }

  /**
   * A value the user entered.
   *
   * @param field the name of the field, such as {@code premium_per_paycheck}, never the value
   * @param enteredAt when the value was entered
   */
  record UserEntered(String field, Instant enteredAt) implements SourceRef {

    /** Checks that the field name is not blank and the time is present. */
    public UserEntered {
      requireNonBlank(field, "field");
      Objects.requireNonNull(enteredAt, "enteredAt must not be null");
    }
  }

  /**
   * A labeled assumption, such as a seed price.
   *
   * @param label what the assumption is
   * @param source where the assumed value comes from
   */
  record Assumption(String label, String source) implements SourceRef {

    /** Checks that the label and the source are not blank. */
    public Assumption {
      requireNonBlank(label, "label");
      requireNonBlank(source, "source");
    }
  }

  /**
   * A value computed from other sourced values.
   *
   * @param parts the sources of the breakdown lines, non-empty and unmodifiable
   */
  record Computed(List<SourceRef> parts) implements SourceRef {

    /** Copies the parts and checks that they are non-empty and contain no null. */
    public Computed {
      Objects.requireNonNull(parts, "parts must not be null");
      if (parts.stream().anyMatch(Objects::isNull)) {
        throw new NullPointerException("parts must not contain null");
      }
      parts = List.copyOf(parts);
      if (parts.isEmpty()) {
        throw new IllegalArgumentException("parts must not be empty");
      }
    }
  }

  private static void requireNonBlank(String value, String name) {
    Objects.requireNonNull(value, name + " must not be null");
    if (value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
  }
}
