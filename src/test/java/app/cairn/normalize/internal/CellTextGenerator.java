package app.cairn.normalize.internal;

import java.util.List;
import java.util.SplittableRandom;

/** Draws cost-sharing cell texts for the parser's property tests (ADR 0006). */
final class CellTextGenerator {

  static final int MAX_LENGTH = 2_000;
  static final int SHORT_LENGTH = 500;

  /** Phrases the grammar accepts, one or more per form. */
  static final List<String> VALID_PHRASES =
      List.of(
          "No charge",
          "No charge; deductible does not apply",
          "No charge after deductible",
          "$0",
          "$30 copay/visit; deductible does not apply",
          "$15 copay/visit, deductible doesn't apply",
          "$15 copay/visit, deductible doesn’t apply",
          "$50 copay after deductible",
          "$15 / visit",
          "$25 copay/visit",
          "$200 / admission",
          "$1,500 copay/stay",
          "$12.50 copay/prescription",
          "20% coinsurance",
          "12.5% coinsurance",
          "0% coinsurance",
          "20% coinsurance after deductible",
          "20% coinsurance; deductible does not apply",
          "10% coinsurance, deductible doesn't apply",
          "$250 copay then 20% coinsurance",
          "$250 copay/admission plus 20% coinsurance",
          "$150 copay/visit + 20% coinsurance",
          "10% coinsurance after $200 copay/ stay, deductible doesn't apply",
          "Not covered");

  private static final List<String> FRAGMENTS =
      List.of(
          "$",
          "%",
          ",",
          "/",
          ";",
          ":",
          ".",
          "+",
          "&",
          "(",
          ")",
          "'",
          "’",
          "-",
          "copay",
          "coinsurance",
          "after",
          "deductible",
          "does",
          "not",
          "doesn't",
          "apply",
          "no",
          "charge",
          "covered",
          "then",
          "plus",
          "for",
          "visit",
          "stay",
          "admission",
          "prescription",
          "day",
          "minimum",
          "maximum",
          "(retail)",
          "(mail order)",
          "Office:",
          "Inpatient:",
          "$1,500",
          "$1,5000",
          "$15.005",
          "$15",
          "20%",
          "12.5%",
          "101%",
          "$0");

  private static final List<String> WHITESPACE = List.of(" ", "  ", "\t", "\n", "\r\n", " ");

  // Non-ASCII letters and digits, a symbol, and a lone surrogate.
  private static final List<String> NOISE =
      List.of("é", "١", "１", "＄", "*", "#", "½", "\ud83d", "\u0000");

  private CellTextGenerator() {}

  /**
   * Returns a text of at most 2,000 characters; four in five are at most 500 characters, so most
   * draws reach the grammar rather than the length cap.
   */
  static String next(SplittableRandom random) {
    int length =
        random.nextInt(5) < 4
            ? random.nextInt(SHORT_LENGTH + 1)
            : SHORT_LENGTH + 1 + random.nextInt(MAX_LENGTH - SHORT_LENGTH);
    StringBuilder text = new StringBuilder(length + 80);
    while (text.length() < length) {
      text.append(piece(random));
    }
    text.setLength(length);
    return text.toString();
  }

  private static String piece(SplittableRandom random) {
    return switch (random.nextInt(6)) {
      case 0 -> pick(random, FRAGMENTS);
      case 1 -> pick(random, WHITESPACE);
      case 2 -> Integer.toString(random.nextInt(100_000));
      case 3 -> pick(random, NOISE);
      case 4 -> pick(random, VALID_PHRASES);
      default -> String.valueOf((char) random.nextInt(0x20, 0x7f));
    };
  }

  /** Returns one of the valid phrases. */
  static String validPhrase(SplittableRandom random) {
    return pick(random, VALID_PHRASES);
  }

  /**
   * Returns the phrase with each space widened to a run of whitespace, whitespace before and after,
   * and sometimes a trailing period. The result stays under 500 characters.
   */
  static String wrap(SplittableRandom random, String phrase) {
    StringBuilder text = new StringBuilder();
    text.append(whitespaceRun(random, 0));
    for (int i = 0; i < phrase.length(); i++) {
      char c = phrase.charAt(i);
      text.append(c == ' ' ? whitespaceRun(random, 1) : String.valueOf(c));
    }
    if (random.nextBoolean()) {
      text.append(whitespaceRun(random, 0)).append('.');
    }
    text.append(whitespaceRun(random, 0));
    return text.toString();
  }

  private static String whitespaceRun(SplittableRandom random, int minimum) {
    StringBuilder run = new StringBuilder();
    int count = minimum + random.nextInt(4);
    for (int i = 0; i < count; i++) {
      run.append(pick(random, WHITESPACE));
    }
    return run.toString();
  }

  private static String pick(SplittableRandom random, List<String> values) {
    return values.get(random.nextInt(values.size()));
  }
}
