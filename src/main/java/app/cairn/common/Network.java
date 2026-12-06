package app.cairn.common;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A provider network column of an SBC. */
public enum Network {
  /** In-network providers. */
  IN_NETWORK("in_network"),
  /** A preferred provider tier, printed as its own column. */
  PREFERRED("preferred"),
  /** Out-of-network providers. */
  OUT_OF_NETWORK("out_of_network");

  private static final Map<String, Network> BY_CODE =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(Network::code, Function.identity()));

  private final String code;

  Network(String code) {
    this.code = code;
  }

  /** Returns the stable lowercase code that stores and exchanges this value. */
  public String code() {
    return code;
  }

  /** Returns the value whose code is exactly {@code code}, or empty for any other text or null. */
  public static Optional<Network> fromCode(String code) {
    return Optional.ofNullable(code).map(BY_CODE::get);
  }
}
