package app.cairn.common;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A kind of plan limit: the deductible, the out-of-pocket maximum, or their separate pharmacy
 * versions.
 */
public enum LimitKind {
  /** The overall deductible. */
  DEDUCTIBLE("deductible"),
  /** The out-of-pocket maximum. */
  OOP_MAX("oop_max"),
  /** A separate deductible for the drug services. */
  RX_DEDUCTIBLE("rx_deductible"),
  /** A separate out-of-pocket maximum for the drug services. */
  RX_OOP_MAX("rx_oop_max");

  private static final Map<String, LimitKind> BY_CODE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(LimitKind::code, Function.identity()));

  private final String code;

  LimitKind(String code) {
    this.code = code;
  }

  /** Returns the stable lowercase code that stores and exchanges this value. */
  public String code() {
    return code;
  }

  /** Returns the value whose code is exactly {@code code}, or empty for any other text or null. */
  public static Optional<LimitKind> fromCode(String code) {
    return Optional.ofNullable(code).map(BY_CODE::get);
  }
}
