package app.cairn.normalize.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CostSharingParserGoldenTest {

  private static final List<GoldenRule> RULES = GoldenRule.loadAll();

  static Stream<GoldenRule> goldenRules() {
    return RULES.stream();
  }

  @Test
  void theAnswerKeyHasExactly180Cases() {
    assertThat(RULES).hasSize(180);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("goldenRules")
  void parsingTheGoldenSourceTextGivesTheGoldenRule(GoldenRule rule) {
    ParsedCostRule result = CostSharingParser.parse(rule.text(), rule.copaysExemptFromDeductible());

    assertThat(result).isEqualTo(rule.toExpected());
  }
}
