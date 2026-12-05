package app.cairn.normalize.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import app.cairn.common.Money;
import app.cairn.normalize.internal.ParsedCostRule.Coinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Copay;
import app.cairn.normalize.internal.ParsedCostRule.CopayPlusCoinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Free;
import app.cairn.normalize.internal.ParsedCostRule.NotCovered;
import app.cairn.normalize.internal.ParsedCostRule.Unparsed;
import java.math.BigDecimal;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class CostSharingParserTest {

  private static final boolean EXEMPT = true;
  private static final boolean NOT_EXEMPT = false;

  private static Copay copay(String amount, boolean deductibleApplies) {
    return new Copay(Money.of(amount), deductibleApplies);
  }

  private static Coinsurance coinsurance(String rate, boolean deductibleApplies) {
    return new Coinsurance(new BigDecimal(rate), deductibleApplies);
  }

  private static CopayPlusCoinsurance copayPlus(
      String amount, String rate, boolean deductibleApplies) {
    return new CopayPlusCoinsurance(Money.of(amount), new BigDecimal(rate), deductibleApplies);
  }

  private static Unparsed unparsed(UnparsedReason reason) {
    return new Unparsed(reason);
  }

  // Criterion 2: the phrase table from the card, full texts.
  static Stream<Arguments> phraseTable() {
    return Stream.of(
        Arguments.of("No charge", NOT_EXEMPT, new Free(false)),
        Arguments.of("No charge; deductible does not apply", NOT_EXEMPT, new Free(false)),
        Arguments.of("No charge after deductible", NOT_EXEMPT, new Free(true)),
        Arguments.of("$0", NOT_EXEMPT, new Free(false)),
        Arguments.of(
            "$30 copay/visit; deductible does not apply", NOT_EXEMPT, copay("30.00", false)),
        Arguments.of(
            "$15 copay/visit, deductible doesn't apply", NOT_EXEMPT, copay("15.00", false)),
        Arguments.of("$50 copay after deductible", EXEMPT, copay("50.00", true)),
        Arguments.of("$15 / visit", NOT_EXEMPT, copay("15.00", true)),
        Arguments.of("$25 copay/visit", EXEMPT, copay("25.00", false)),
        Arguments.of("$200 / admission", NOT_EXEMPT, copay("200.00", true)),
        Arguments.of("20% coinsurance", EXEMPT, coinsurance("0.2000", true)),
        Arguments.of("20% coinsurance after deductible", NOT_EXEMPT, coinsurance("0.2000", true)),
        Arguments.of(
            "20% coinsurance; deductible does not apply", NOT_EXEMPT, coinsurance("0.2000", false)),
        Arguments.of(
            "10% coinsurance, deductible doesn't apply", NOT_EXEMPT, coinsurance("0.1000", false)),
        Arguments.of(
            "$250 copay then 20% coinsurance", NOT_EXEMPT, copayPlus("250.00", "0.2000", true)),
        Arguments.of(
            "$250 copay/admission plus 20% coinsurance",
            NOT_EXEMPT, copayPlus("250.00", "0.2000", true)),
        Arguments.of(
            "$150 copay/visit + 20% coinsurance", EXEMPT, copayPlus("150.00", "0.2000", true)),
        Arguments.of(
            "10% coinsurance after $200 copay/ stay, deductible doesn't apply",
            NOT_EXEMPT, copayPlus("200.00", "0.1000", false)),
        Arguments.of("Not covered", NOT_EXEMPT, new NotCovered()),
        Arguments.of("$15 / banana", NOT_EXEMPT, unparsed(UnparsedReason.UNKNOWN_PHRASE)),
        Arguments.of(
            "See your plan document", NOT_EXEMPT, unparsed(UnparsedReason.UNKNOWN_PHRASE)));
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" exempt={1} -> {2}")
  @MethodSource("phraseTable")
  void phraseTableParsesAsTheCardShows(String text, boolean exempt, ParsedCostRule expected) {
    ParsedCostRule result = CostSharingParser.parse(text, exempt);

    assertThat(result).isEqualTo(expected);
  }

  // Criterion 1: the accepted syntax.
  static Stream<Arguments> acceptedSyntax() {
    return Stream.of(
        Arguments.of("$1,500 copay/visit", copay("1500.00", true)),
        Arguments.of("$1,234,567 copay/visit", copay("1234567.00", true)),
        Arguments.of("$1,234,567,890 copay/visit", copay("1234567890.00", true)),
        Arguments.of("$1234567890 copay/visit", copay("1234567890.00", true)),
        Arguments.of("$15.5 copay/visit", copay("15.50", true)),
        Arguments.of("$15.05 copay/visit", copay("15.05", true)),
        Arguments.of("$1,500.25 copay/visit", copay("1500.25", true)),
        Arguments.of("12.5% coinsurance", coinsurance("0.1250", true)),
        Arguments.of("12.55% coinsurance", coinsurance("0.1255", true)),
        Arguments.of("100% coinsurance", coinsurance("1.0000", true)),
        Arguments.of("0% coinsurance", coinsurance("0.0000", true)),
        Arguments.of("$15 copay/visit", copay("15.00", true)),
        Arguments.of("$15 copay/stay", copay("15.00", true)),
        Arguments.of("$15 copay/admission", copay("15.00", true)),
        Arguments.of("$15 copay/prescription", copay("15.00", true)),
        Arguments.of("$15 copay/day", copay("15.00", true)),
        Arguments.of("$15 copay/ stay", copay("15.00", true)),
        Arguments.of("$15 copay /stay", copay("15.00", true)),
        Arguments.of("$15 copay / stay", copay("15.00", true)),
        Arguments.of("$15/visit", copay("15.00", true)),
        Arguments.of("$15 copay", copay("15.00", true)),
        Arguments.of("$0", new Free(false)),
        Arguments.of("$0.00", new Free(false)),
        Arguments.of("$0 after deductible", new Free(true)),
        Arguments.of("$0 copay/visit", copay("0.00", true)),
        Arguments.of("$15 copay/visit, deductible doesn’t apply", copay("15.00", false)),
        Arguments.of("$15 copay/visit; deductible doesn't apply", copay("15.00", false)),
        Arguments.of("$15 copay/visit, deductible does not apply", copay("15.00", false)),
        Arguments.of("NO CHARGE", new Free(false)),
        Arguments.of("Not Covered", new NotCovered()),
        Arguments.of("$15 COPAY/VISIT, DEDUCTIBLE DOESN'T APPLY", copay("15.00", false)),
        Arguments.of("20% Coinsurance After Deductible", coinsurance("0.2000", true)),
        Arguments.of("  $15   copay /  visit  ", copay("15.00", true)),
        Arguments.of("$15\tcopay/visit,\n deductible  doesn't\r\napply", copay("15.00", false)),
        Arguments.of("No charge", new Free(false)),
        Arguments.of("No charge.", new Free(false)),
        Arguments.of("20% coinsurance after deductible. ", coinsurance("0.2000", true)),
        Arguments.of("$15 / visit.", copay("15.00", true)),
        Arguments.of("$250 copay + 20% coinsurance", copayPlus("250.00", "0.2000", true)),
        Arguments.of(
            "$250 copay then 20% coinsurance; deductible does not apply",
            copayPlus("250.00", "0.2000", false)),
        Arguments.of(
            "$250 copay then 20% coinsurance after deductible",
            copayPlus("250.00", "0.2000", true)),
        Arguments.of("10% coinsurance after $200 copay/stay", copayPlus("200.00", "0.1000", true)));
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
  @MethodSource("acceptedSyntax")
  void acceptedSyntaxParsesToTheTypedRule(String text, ParsedCostRule expected) {
    ParsedCostRule result = CostSharingParser.parse(text, NOT_EXEMPT);

    assertThat(result).isEqualTo(expected);
  }

  static Stream<String> rejectedSyntax() {
    return Stream.of(
        "",
        " ",
        " \t\n ",
        "$١٥ copay/visit",
        "٢٠% coinsurance",
        "$15",
        "$15 copay/",
        "$15 copay/week",
        "$15 /",
        "$ 15 copay/visit",
        "15 copay/visit",
        "20 coinsurance",
        "20%",
        "20% coinsurance after",
        "No charge..",
        "Not covered after deductible",
        "$15 copay/visit;",
        "$15 copay/visit deductible doesn't apply",
        "-$15 copay/visit",
        "$15 copay then 20%",
        "20% coinsurance after $200",
        "Nó charge",
        "＄１５ copay/visit");
  }

  @ParameterizedTest(name = "[{index}] \"{0}\"")
  @MethodSource("rejectedSyntax")
  void textOutsideTheGrammarIsAnUnknownPhrase(String text) {
    ParsedCostRule result = CostSharingParser.parse(text, NOT_EXEMPT);

    assertThat(result).isEqualTo(unparsed(UnparsedReason.UNKNOWN_PHRASE));
  }

  @Test
  void nullTextThrowsWithAFixedMessage() {
    assertThatNullPointerException()
        .isThrownBy(() -> CostSharingParser.parse(null, NOT_EXEMPT))
        .withMessage("cellText must not be null");
  }

  @Test
  void textOfExactly500CharactersIsStillParsed() {
    String text = "No charge" + " ".repeat(491);

    ParsedCostRule result = CostSharingParser.parse(text, NOT_EXEMPT);

    assertThat(text).hasSize(500);
    assertThat(result).isEqualTo(new Free(false));
  }

  @Test
  void textOver500CharactersIsAnUnknownPhrase() {
    String text = "No charge" + " ".repeat(492);

    ParsedCostRule result = CostSharingParser.parse(text, NOT_EXEMPT);

    assertThat(text).hasSize(501);
    assertThat(result).isEqualTo(unparsed(UnparsedReason.UNKNOWN_PHRASE));
  }

  // The plan-level exemption applies only to a bare copay.
  static Stream<Arguments> exemptionOnlyForBareCopay() {
    return Stream.of(
        Arguments.of("$15 / visit", copay("15.00", false)),
        Arguments.of("$15 copay", copay("15.00", false)),
        Arguments.of("$50 copay after deductible", copay("50.00", true)),
        Arguments.of("$30 copay/visit; deductible does not apply", copay("30.00", false)),
        Arguments.of("No charge", new Free(false)),
        Arguments.of("No charge after deductible", new Free(true)),
        Arguments.of("$0", new Free(false)),
        Arguments.of("20% coinsurance", coinsurance("0.2000", true)),
        Arguments.of("$250 copay then 20% coinsurance", copayPlus("250.00", "0.2000", true)),
        Arguments.of("10% coinsurance after $200 copay/stay", copayPlus("200.00", "0.1000", true)),
        Arguments.of("Not covered", new NotCovered()));
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" exempt -> {1}")
  @MethodSource("exemptionOnlyForBareCopay")
  void planExemptionChangesOnlyABareCopay(String text, ParsedCostRule expected) {
    ParsedCostRule result = CostSharingParser.parse(text, EXEMPT);

    assertThat(result).isEqualTo(expected);
  }

  // Criterion 3: every distinct unparsed golden text has its expected reason.
  static Stream<Arguments> goldenUnparsedTexts() {
    return GoldenRule.UNPARSED_REASONS.entrySet().stream()
        .map(e -> Arguments.of(e.getKey(), e.getValue()));
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
  @MethodSource("goldenUnparsedTexts")
  void goldenUnparsedTextHasItsExpectedReason(String text, UnparsedReason expected) {
    ParsedCostRule notExempt = CostSharingParser.parse(text, NOT_EXEMPT);
    ParsedCostRule exempt = CostSharingParser.parse(text, EXEMPT);

    assertThat(notExempt).isEqualTo(unparsed(expected));
    assertThat(exempt).isEqualTo(unparsed(expected));
  }

  // Criterion 3: reason precedence on synthetic cells.
  static Stream<Arguments> reasonPrecedence() {
    return Stream.of(
        Arguments.of(
            "20% coinsurance; $10 minimum & $100 maximum (retail)", UnparsedReason.MINIMUM_MAXIMUM),
        Arguments.of(
            "Office: 20% coinsurance, minimum and maximum", UnparsedReason.MINIMUM_MAXIMUM),
        Arguments.of("20% coinsurance; $10 minimum", UnparsedReason.EXTRA_CONDITION),
        Arguments.of("No charge; waived for (retail)", UnparsedReason.EXTRA_CONDITION),
        Arguments.of("$15 copay/visit; limited to 20 visits", UnparsedReason.EXTRA_CONDITION),
        Arguments.of("$15 copay/visit for Office: visits", UnparsedReason.EXTRA_CONDITION),
        Arguments.of("No charge for preventive care", UnparsedReason.EXTRA_CONDITION),
        Arguments.of("Not covered; see plan", UnparsedReason.EXTRA_CONDITION),
        Arguments.of("No charge; deductible applies", UnparsedReason.EXTRA_CONDITION),
        Arguments.of("Office: No charge", UnparsedReason.SETTING_SPLIT),
        Arguments.of("No charge (retail)", UnparsedReason.SETTING_SPLIT),
        Arguments.of("$10 copay (mail)", UnparsedReason.SETTING_SPLIT),
        Arguments.of("$10 copay (mail order)", UnparsedReason.SETTING_SPLIT),
        Arguments.of("$10 copay (MAIL ORDER)", UnparsedReason.SETTING_SPLIT),
        Arguments.of("Copay waived for newborns", UnparsedReason.UNKNOWN_PHRASE),
        Arguments.of("No charge;", UnparsedReason.UNKNOWN_PHRASE),
        Arguments.of("$15 copay/visit for", UnparsedReason.UNKNOWN_PHRASE),
        Arguments.of("No charge (pharmacy)", UnparsedReason.UNKNOWN_PHRASE),
        Arguments.of("20% coinsurance up to a maximum", UnparsedReason.UNKNOWN_PHRASE),
        // One amount or rate only, so minimum and maximum must win over the extra condition.
        Arguments.of("30% coinsurance; minimum and maximum apply", UnparsedReason.MINIMUM_MAXIMUM),
        Arguments.of("30% coinsurance for minimum & maximum", UnparsedReason.MINIMUM_MAXIMUM),
        Arguments.of("$10 copay/prescription; minimum and maximum", UnparsedReason.MINIMUM_MAXIMUM),
        // Stricter reading accepted by the orchestrator: any second amount is unknown.
        Arguments.of(
            "10% coinsurance after $200 copay/stay; waived over $5,000",
            UnparsedReason.UNKNOWN_PHRASE));
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
  @MethodSource("reasonPrecedence")
  void unparsedReasonFollowsThePrecedence(String text, UnparsedReason expected) {
    ParsedCostRule result = CostSharingParser.parse(text, NOT_EXEMPT);

    assertThat(result).isEqualTo(unparsed(expected));
  }

  // Criterion 5: amounts Money would reject, rates above 100%, and repeated roles.
  @ParameterizedTest(name = "[{index}] \"{0}\"")
  @ValueSource(
      strings = {
        "$12345678901 copay/visit",
        "$12,345,678,901 copay/visit",
        "$00000000015 copay/visit",
        "$1,5000 copay/visit",
        "$1,50 copay/visit",
        "$1,5 copay/visit",
        "$1234,567 copay/visit",
        "$1,500,00 copay/visit",
        "$1,1,1,1 copay/visit",
        "$15.005 copay/visit",
        "$15.123456789 copay/visit",
        "$0.001",
        "101% coinsurance",
        "100.01% coinsurance",
        "1000% coinsurance",
        "12.345% coinsurance",
        "$250 copay then 120% coinsurance",
        "120% coinsurance after $200 copay/stay",
        "$15 copay/visit $20 copay/visit",
        "$15 copay/visit; $20 copay/visit",
        "$15 copay/visit; $15 copay/visit",
        "$15 / visit for $20 / visit",
        "20% coinsurance; 30% coinsurance",
        "20% coinsurance; 20% coinsurance",
        "$15 copay/visit; copay waived over $1,5000",
        "$15 copay/visit; waived over 200%",
        "Office: $1,5000 copay/visit",
        "$10.001 minimum & $100 maximum"
      })
  void numbersMoneyWouldRejectAndRepeatedRolesAreUnknownPhrases(String text) {
    ParsedCostRule result = CostSharingParser.parse(text, NOT_EXEMPT);

    assertThat(result).isEqualTo(unparsed(UnparsedReason.UNKNOWN_PHRASE));
  }
}
