package app.cairn.common;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The kind of plan an SBC describes. */
public enum PlanKind {
  /** A medical plan. */
  MEDICAL("medical"),
  /** A dental plan. */
  DENTAL("dental"),
  /** A vision plan. */
  VISION("vision");

  private static final Map<String, PlanKind> BY_CODE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(PlanKind::code, Function.identity()));

  private final String code;

  PlanKind(String code) {
    this.code = code;
  }

  /** Returns the stable lowercase code that stores and exchanges this value. */
  public String code() {
    return code;
  }

  /** Returns the value whose code is exactly {@code code}, or empty for any other text or null. */
  public static Optional<PlanKind> fromCode(String code) {
    return Optional.ofNullable(code).map(BY_CODE::get);
  }
}
