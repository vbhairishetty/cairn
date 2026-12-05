package app.cairn.normalize.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class CellTextGeneratorTest {

  private static final long SEED = 20261204L;
  private static final int DRAWS = 1_000;

  private static List<String> draw(Function<SplittableRandom, String> source) {
    SplittableRandom random = new SplittableRandom(SEED);
    return Stream.generate(() -> source.apply(random)).limit(DRAWS).toList();
  }

  private static String withoutWhitespace(String text) {
    StringBuilder kept = new StringBuilder();
    text.chars()
        .filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c))
        .forEach(c -> kept.append((char) c));
    return kept.toString();
  }

  @Test
  void nextIsDeterministicForTheSameSeed() {
    List<String> first = draw(CellTextGenerator::next);

    List<String> second = draw(CellTextGenerator::next);

    assertThat(first).isEqualTo(second);
  }

  @Test
  void nextStaysWithin2000CharactersAndMostlyUnderTheCap() {
    List<String> texts = draw(CellTextGenerator::next);

    assertThat(texts).allSatisfy(t -> assertThat(t.length()).isBetween(0, 2_000));
    assertThat(texts.stream().filter(t -> t.length() <= 500).count()).isGreaterThan(700L);
    assertThat(texts).anyMatch(t -> t.length() > 500);
    assertThat(texts).anyMatch(t -> t.length() > 1_900);
  }

  @Test
  void nextMixesEveryKindOfCharacterTheCardNames() {
    List<String> texts = draw(CellTextGenerator::next);

    assertThat(texts).anyMatch(t -> t.contains("$"));
    assertThat(texts).anyMatch(t -> t.contains("%"));
    assertThat(texts).anyMatch(t -> t.contains(","));
    assertThat(texts).anyMatch(t -> t.contains("/"));
    assertThat(texts).anyMatch(t -> t.chars().anyMatch(c -> c >= '0' && c <= '9'));
    assertThat(texts).anyMatch(t -> t.contains("\t") || t.contains("\n"));
    assertThat(texts).anyMatch(t -> t.contains("copay") && t.contains("coinsurance"));
    assertThat(texts).anyMatch(t -> t.chars().anyMatch(c -> c > 0x7e));
  }

  @Test
  void validPhraseDrawsEveryPhraseAndNothingElse() {
    List<String> phrases = draw(CellTextGenerator::validPhrase);

    assertThat(phrases).isSubsetOf(CellTextGenerator.VALID_PHRASES);
    assertThat(phrases).containsAll(CellTextGenerator.VALID_PHRASES);
  }

  @Test
  void wrapOnlyAddsWhitespaceAndATrailingPeriod() {
    List<String> wrapped = draw(r -> CellTextGenerator.wrap(r, "$15 copay/visit"));

    assertThat(wrapped)
        .allSatisfy(
            w -> assertThat(withoutWhitespace(w)).isIn("$15copay/visit", "$15copay/visit."));
    assertThat(wrapped).allSatisfy(w -> assertThat(w.length()).isLessThan(500));
  }

  @Test
  void wrapSometimesAddsAPeriodAndOuterWhitespace() {
    List<String> wrapped = draw(r -> CellTextGenerator.wrap(r, "No charge"));

    assertThat(wrapped).anyMatch(w -> w.strip().endsWith("."));
    assertThat(wrapped).anyMatch(w -> !w.strip().endsWith("."));
    assertThat(wrapped).anyMatch(w -> !w.equals(w.strip()));
    assertThat(wrapped).anyMatch(w -> !w.contains("No charge"));
  }
}
