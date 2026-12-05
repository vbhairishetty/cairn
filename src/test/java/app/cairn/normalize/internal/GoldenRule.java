package app.cairn.normalize.internal;

import app.cairn.common.Money;
import app.cairn.normalize.internal.ParsedCostRule.Coinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Copay;
import app.cairn.normalize.internal.ParsedCostRule.CopayPlusCoinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Free;
import app.cairn.normalize.internal.ParsedCostRule.NotCovered;
import app.cairn.normalize.internal.ParsedCostRule.Unparsed;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One {@code cost_rules[]} entry of a golden plan file, with the plan's copay exemption, and the
 * parse result it expects.
 */
record GoldenRule(
    String plan,
    String service,
    String network,
    String type,
    String copay,
    String coinsuranceRate,
    Boolean deductibleApplies,
    String text,
    boolean copaysExemptFromDeductible) {

  static final Path FIXTURES = Path.of("src/test/resources/fixtures/sbc");

  // Premera's page 1 says the deductible does not apply to copayments; Kaiser and Aetna do not.
  static final Map<String, Boolean> PLANS =
      Map.of(
          "kaiser-seattle-most-standard-2026", false,
          "aetna-seattle-most-preventive-2026", false,
          "premera-standard-ppo-2026", true);

  // The card's criterion 3 table: the expected reason for every distinct unparsed golden text.
  static final Map<String, UnparsedReason> UNPARSED_REASONS =
      Map.ofEntries(
          Map.entry(
              "30% coinsurance with minimum & maximum/prescripti on, deductible doesn't apply: $10"
                  + " minimum & $100 maximum (retail), $20 minimum & $200 maximum (mail order)",
              UnparsedReason.MINIMUM_MAXIMUM),
          Map.entry(
              "40% coinsurance with minimum & maximum/prescripti on, deductible doesn't apply: $10"
                  + " minimum & $100 maximum (retail), $20 minimum & $200 maximum (mail order)",
              UnparsedReason.MINIMUM_MAXIMUM),
          Map.entry(
              "10% coinsurance after $200 copay/ stay, deductible doesn't apply; copay waived for"
                  + " newborn hospital expenses",
              UnparsedReason.EXTRA_CONDITION),
          Map.entry(
              "40% coinsurance after $200 copay/ stay, deductible doesn't apply; copay waived for"
                  + " newborn hospital expenses",
              UnparsedReason.EXTRA_CONDITION),
          Map.entry("$15 / visit for refractive exam", UnparsedReason.EXTRA_CONDITION),
          Map.entry(
              "Office: $15 copay/visit, deductible doesn't apply: other outpatient services: no"
                  + " charge",
              UnparsedReason.SETTING_SPLIT),
          Map.entry("$15 (retail); $45 (mail order) / prescription", UnparsedReason.SETTING_SPLIT),
          Map.entry("$30 (retail); $90 (mail order) / prescription", UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Outpatient: $15 / visit Inpatient: $200 / admission", UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "$9 copay/prescription (retail), $27 copay/prescription (mail)",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "$9 copay/prescription + 40% coinsurance (retail), not covered (mail)",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "30% copay/prescription + 40% coinsurance (retail), not covered (mail)",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Non-pref. generic: 50% coinsurance Non-pref. brand: 50% coinsurance Non-pref."
                  + " specialty: 50% coinsurance",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Non-pref. generic: 50% coinsurance + 40% coinsurance (retail), not covered (mail)"
                  + " Non-pref. brand: 50% coinsurance + 40% coinsurance (retail), not covered"
                  + " (mail) Non-pref. specialty: Not covered",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Hospital-based: $150 copay/visit + 20% coinsurance Freestanding center: 20%"
                  + " coinsurance",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Hospital-based: $150 copay/visit + 20% coinsurance Freestanding center: 50%"
                  + " coinsurance",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Office Visit: $25 copay/visit Facility: 20% coinsurance",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Outpatient: $50 copay/visit Inpatient: 20% coinsurance",
              UnparsedReason.SETTING_SPLIT),
          Map.entry(
              "Applicable cost as noted above for generic or brand drugs",
              UnparsedReason.UNKNOWN_PHRASE),
          Map.entry(
              "Applicable Preferred generic or Preferred brand cost shares apply.",
              UnparsedReason.UNKNOWN_PHRASE));

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Builds the parse result this entry expects. */
  ParsedCostRule toExpected() {
    return switch (type) {
      case "free" -> new Free(deductibleApplies);
      case "copay" -> new Copay(Money.of(copay), deductibleApplies);
      case "coinsurance" -> new Coinsurance(new BigDecimal(coinsuranceRate), deductibleApplies);
      case "copay_plus_coinsurance" ->
          new CopayPlusCoinsurance(
              Money.of(copay), new BigDecimal(coinsuranceRate), deductibleApplies);
      case "not_covered" -> new NotCovered();
      case "unparsed" ->
          new Unparsed(
              Objects.requireNonNull(
                  UNPARSED_REASONS.get(text), "no expected reason for an unparsed golden text"));
      default -> throw new IllegalStateException("unknown cost rule type " + type);
    };
  }

  /** Loads every cost rule of the three golden files, in file order. */
  static List<GoldenRule> loadAll() {
    return PLANS.keySet().stream().sorted().flatMap(GoldenRule::load).toList();
  }

  static Stream<GoldenRule> load(String plan) {
    boolean exempt = PLANS.get(plan);
    JsonNode root = JSON.readTree(read(FIXTURES.resolve(plan + ".golden.json")));
    List<GoldenRule> rules = new ArrayList<>();
    root.get("cost_rules").forEach(node -> rules.add(fromJson(plan, node, exempt)));
    return rules.stream();
  }

  private static GoldenRule fromJson(String plan, JsonNode node, boolean exempt) {
    return new GoldenRule(
        plan,
        node.get("service").stringValue(),
        node.get("network").stringValue(),
        node.get("type").stringValue(),
        nullableString(node.get("copay")),
        nullableString(node.get("coinsurance_rate")),
        node.get("deductible_applies").isNull()
            ? null
            : node.get("deductible_applies").booleanValue(),
        node.get("source").get("text").stringValue(),
        exempt);
  }

  private static String nullableString(JsonNode node) {
    return node.isNull() ? null : node.stringValue();
  }

  private static String read(Path path) {
    try {
      return Files.readString(path);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
