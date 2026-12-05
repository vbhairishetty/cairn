package app.cairn.normalize.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import app.cairn.common.Money;
import app.cairn.normalize.internal.ParsedCostRule.Coinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Copay;
import app.cairn.normalize.internal.ParsedCostRule.CopayPlusCoinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Free;
import app.cairn.normalize.internal.ParsedCostRule.NotCovered;
import app.cairn.normalize.internal.ParsedCostRule.Unparsed;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class GoldenRuleTest {

  private static GoldenRule rule(
      String type, String copay, String rate, Boolean deductibleApplies, String text) {
    return new GoldenRule(
        "plan", "primary_care", "in_network", type, copay, rate, deductibleApplies, text, false);
  }

  @Test
  void freeBecomesFreeWithItsDeductibleFlag() {
    GoldenRule free = rule("free", null, null, true, "No charge after deductible");

    assertThat(free.toExpected()).isEqualTo(new Free(true));
  }

  @Test
  void copayBecomesCopayAtScaleTwo() {
    GoldenRule copay = rule("copay", "15.00", null, false, "$15 / visit");

    ParsedCostRule expected = copay.toExpected();

    assertThat(expected).isEqualTo(new Copay(Money.of("15.00"), false));
    assertThat(((Copay) expected).copay().amount().scale()).isEqualTo(2);
  }

  @Test
  void coinsuranceKeepsTheRateAtScaleFour() {
    GoldenRule coinsurance = rule("coinsurance", null, "0.2000", true, "20% coinsurance");

    ParsedCostRule expected = coinsurance.toExpected();

    assertThat(expected).isEqualTo(new Coinsurance(new BigDecimal("0.2000"), true));
    assertThat(((Coinsurance) expected).coinsuranceRate().scale()).isEqualTo(4);
  }

  @Test
  void copayPlusCoinsuranceKeepsBothParts() {
    GoldenRule both =
        rule("copay_plus_coinsurance", "150.00", "0.2000", true, "$150 copay/visit + 20%");

    assertThat(both.toExpected())
        .isEqualTo(new CopayPlusCoinsurance(Money.of("150.00"), new BigDecimal("0.2000"), true));
  }

  @Test
  void notCoveredBecomesNotCovered() {
    GoldenRule notCovered = rule("not_covered", null, null, null, "Not covered");

    assertThat(notCovered.toExpected()).isEqualTo(new NotCovered());
  }

  @Test
  void unparsedTakesItsReasonFromTheCardTable() {
    GoldenRule unparsed = rule("unparsed", null, null, null, "$15 / visit for refractive exam");

    assertThat(unparsed.toExpected()).isEqualTo(new Unparsed(UnparsedReason.EXTRA_CONDITION));
  }

  @Test
  void unparsedTextMissingFromTheTableFails() {
    GoldenRule unparsed = rule("unparsed", null, null, null, "text not in the table");

    assertThatNullPointerException()
        .isThrownBy(unparsed::toExpected)
        .withMessage("no expected reason for an unparsed golden text");
  }

  @Test
  void unknownTypeFails() {
    GoldenRule unknown = rule("discount", null, null, null, "10% off");

    assertThatIllegalStateException().isThrownBy(unknown::toExpected);
  }

  @Test
  void loadAllReadsSixtyRulesFromEachOfTheThreeGoldenFiles() {
    List<GoldenRule> rules = GoldenRule.loadAll();

    assertThat(rules).hasSize(180);
    assertThat(
            rules.stream().collect(Collectors.groupingBy(GoldenRule::plan, Collectors.counting())))
        .containsOnlyKeys(GoldenRule.PLANS.keySet())
        .allSatisfy((plan, count) -> assertThat(count).isEqualTo(60L));
  }

  @Test
  void onlyPremeraIsExemptFromTheDeductibleForCopays() {
    List<GoldenRule> rules = GoldenRule.loadAll();

    assertThat(rules)
        .filteredOn(GoldenRule::copaysExemptFromDeductible)
        .extracting(GoldenRule::plan)
        .containsOnly("premera-standard-ppo-2026");
    assertThat(rules).filteredOn(GoldenRule::copaysExemptFromDeductible).hasSize(60);
  }

  @Test
  void reasonTableCoversExactlyTheTwentyDistinctUnparsedGoldenTexts() {
    Set<String> unparsedTexts =
        GoldenRule.loadAll().stream()
            .filter(r -> r.type().equals("unparsed"))
            .map(GoldenRule::text)
            .collect(Collectors.toSet());

    assertThat(unparsedTexts).hasSize(20);
    assertThat(GoldenRule.UNPARSED_REASONS.keySet()).isEqualTo(unparsedTexts);
  }

  @Test
  void loadKeepsTheSourceTextUnchanged() {
    List<GoldenRule> rules = GoldenRule.loadAll();

    assertThat(rules)
        .extracting(GoldenRule::text)
        .contains("10% coinsurance after $200 copay/ stay, deductible doesn't apply");
  }
}
