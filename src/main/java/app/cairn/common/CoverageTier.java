package app.cairn.common;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Who a plan covers, as the user chose it in the profile. */
public enum CoverageTier {
  /** The employee only. */
  SELF("self"),
  /** The employee and a spouse. */
  SELF_SPOUSE("self_spouse"),
  /** The employee and children. */
  SELF_CHILDREN("self_children"),
  /** The employee, a spouse and children. */
  FAMILY("family");

  private static final Map<String, CoverageTier> BY_CODE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(CoverageTier::code, Function.identity()));

  private final String code;

  CoverageTier(String code) {
    this.code = code;
  }

  /** Returns the stable lowercase code that stores and exchanges this value. */
  public String code() {
    return code;
  }

  /** Returns the value whose code is exactly {@code code}, or empty for any other text or null. */
  public static Optional<CoverageTier> fromCode(String code) {
    return Optional.ofNullable(code).map(BY_CODE::get);
  }

  /** Returns the limit tier that applies: individual for self only, family for any other tier. */
  public LimitTier limitTier() {
    return this == SELF ? LimitTier.INDIVIDUAL : LimitTier.FAMILY;
  }
}
