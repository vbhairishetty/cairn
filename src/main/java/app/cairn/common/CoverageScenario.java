package app.cairn.common;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A coverage example printed on every SBC. */
public enum CoverageScenario {
  /** The having-a-baby example. */
  HAVING_BABY("having_baby"),
  /** The managing-type-2-diabetes example. */
  MANAGING_DIABETES("managing_diabetes"),
  /** The simple-fracture example. */
  SIMPLE_FRACTURE("simple_fracture");

  private static final Map<String, CoverageScenario> BY_CODE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(CoverageScenario::code, Function.identity()));

  private final String code;

  CoverageScenario(String code) {
    this.code = code;
  }

  /** Returns the stable lowercase code that stores and exchanges this value. */
  public String code() {
    return code;
  }

  /** Returns the value whose code is exactly {@code code}, or empty for any other text or null. */
  public static Optional<CoverageScenario> fromCode(String code) {
    return Optional.ofNullable(code).map(BY_CODE::get);
  }
}
