package app.cairn.common;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Whether a deductible or out-of-pocket maximum applies to one person or to a family. */
public enum LimitTier {
  /** The limit for one person. */
  INDIVIDUAL("individual"),
  /** The limit for a family. */
  FAMILY("family");

  private static final Map<String, LimitTier> BY_CODE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(LimitTier::code, Function.identity()));

  private final String code;

  LimitTier(String code) {
    this.code = code;
  }

  /** Returns the stable lowercase code that stores and exchanges this value. */
  public String code() {
    return code;
  }

  /** Returns the value whose code is exactly {@code code}, or empty for any other text or null. */
  public static Optional<LimitTier> fromCode(String code) {
    return Optional.ofNullable(code).map(BY_CODE::get);
  }
}
