package app.cairn.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SharedEnumsTest {

  private static final String SCHEMA = "/schema/cairn-plan-v2.json";

  @Test
  void serviceHasTheSchemaServicesInSchemaOrder() throws IOException {
    List<String> schemaCodes = schemaEnum("/$defs/service/enum");

    List<String> codes = Arrays.stream(Service.values()).map(Service::code).toList();

    assertThat(schemaCodes).hasSize(36);
    assertThat(codes).containsExactlyElementsOf(schemaCodes);
  }

  @Test
  void networkCodesMatchTheSchema() throws IOException {
    List<String> codes = Arrays.stream(Network.values()).map(Network::code).toList();

    assertThat(codes).containsExactly("in_network", "preferred", "out_of_network");
    assertThat(codes).containsExactlyElementsOf(schemaEnum("/$defs/network/enum"));
  }

  @Test
  void limitTierCodesMatchTheSchema() throws IOException {
    List<String> codes = Arrays.stream(LimitTier.values()).map(LimitTier::code).toList();

    assertThat(codes).containsExactly("individual", "family");
    assertThat(codes)
        .containsExactlyElementsOf(schemaEnum("/properties/limits/items/properties/tier/enum"));
  }

  @Test
  void limitKindCodesMatchTheSchema() throws IOException {
    List<String> codes = Arrays.stream(LimitKind.values()).map(LimitKind::code).toList();

    assertThat(codes).containsExactly("deductible", "oop_max", "rx_deductible", "rx_oop_max");
    assertThat(codes)
        .containsExactlyElementsOf(schemaEnum("/properties/limits/items/properties/kind/enum"));
  }

  @Test
  void coverageScenarioCodesMatchTheSchema() throws IOException {
    List<String> codes =
        Arrays.stream(CoverageScenario.values()).map(CoverageScenario::code).toList();

    assertThat(codes).containsExactly("having_baby", "managing_diabetes", "simple_fracture");
    assertThat(codes)
        .containsExactlyElementsOf(
            schemaEnum("/properties/coverage_examples/items/properties/scenario/enum"));
  }

  @Test
  void coverageTierCodesAreTheProfileTiers() {
    List<String> codes = Arrays.stream(CoverageTier.values()).map(CoverageTier::code).toList();

    assertThat(codes).containsExactly("self", "self_spouse", "self_children", "family");
  }

  @Test
  void planKindCodesAreTheThreePlanKinds() {
    List<String> codes = Arrays.stream(PlanKind.values()).map(PlanKind::code).toList();

    assertThat(codes).containsExactly("medical", "dental", "vision");
  }

  @ParameterizedTest
  @EnumSource(Service.class)
  void serviceFromCodeRoundTrips(Service service) {
    assertThat(Service.fromCode(service.code())).contains(service);
  }

  @ParameterizedTest
  @EnumSource(Network.class)
  void networkFromCodeRoundTrips(Network network) {
    assertThat(Network.fromCode(network.code())).contains(network);
  }

  @ParameterizedTest
  @EnumSource(LimitTier.class)
  void limitTierFromCodeRoundTrips(LimitTier tier) {
    assertThat(LimitTier.fromCode(tier.code())).contains(tier);
  }

  @ParameterizedTest
  @EnumSource(CoverageTier.class)
  void coverageTierFromCodeRoundTrips(CoverageTier tier) {
    assertThat(CoverageTier.fromCode(tier.code())).contains(tier);
  }

  @ParameterizedTest
  @EnumSource(LimitKind.class)
  void limitKindFromCodeRoundTrips(LimitKind kind) {
    assertThat(LimitKind.fromCode(kind.code())).contains(kind);
  }

  @ParameterizedTest
  @EnumSource(PlanKind.class)
  void planKindFromCodeRoundTrips(PlanKind kind) {
    assertThat(PlanKind.fromCode(kind.code())).contains(kind);
  }

  @ParameterizedTest
  @EnumSource(CoverageScenario.class)
  void coverageScenarioFromCodeRoundTrips(CoverageScenario scenario) {
    assertThat(CoverageScenario.fromCode(scenario.code())).contains(scenario);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        "PRIMARY_CARE",
        "Primary_care",
        " primary_care",
        "primary_care ",
        "primary-care",
        "unknown",
        "IN_NETWORK",
        "Family",
        "OOP_MAX",
        "MEDICAL",
        "HAVING_BABY"
      })
  void fromCodeIsEmptyForAnythingButAnExactCode(String code) {
    List<Optional<?>> results =
        List.of(
            Service.fromCode(code),
            Network.fromCode(code),
            LimitTier.fromCode(code),
            CoverageTier.fromCode(code),
            LimitKind.fromCode(code),
            PlanKind.fromCode(code),
            CoverageScenario.fromCode(code));

    assertThat(results).allSatisfy(result -> assertThat(result).isEmpty());
  }

  @Test
  void exactlyTheFourDrugServicesArePharmacy() {
    List<Service> pharmacy = Arrays.stream(Service.values()).filter(Service::isPharmacy).toList();

    assertThat(pharmacy)
        .containsExactly(
            Service.GENERIC_RX,
            Service.PREFERRED_BRAND_RX,
            Service.NON_PREFERRED_BRAND_RX,
            Service.SPECIALTY_RX);
  }

  @ParameterizedTest
  @MethodSource("limitTiers")
  void coverageTierMapsToItsLimitTier(CoverageTier tier, LimitTier expected) {
    assertThat(tier.limitTier()).isEqualTo(expected);
  }

  static Stream<Arguments> limitTiers() {
    return Stream.of(
        Arguments.of(CoverageTier.SELF, LimitTier.INDIVIDUAL),
        Arguments.of(CoverageTier.SELF_SPOUSE, LimitTier.FAMILY),
        Arguments.of(CoverageTier.SELF_CHILDREN, LimitTier.FAMILY),
        Arguments.of(CoverageTier.FAMILY, LimitTier.FAMILY));
  }

  private static List<String> schemaEnum(String pointer) throws IOException {
    try (InputStream in = SharedEnumsTest.class.getResourceAsStream(SCHEMA)) {
      assertThat(in).as(SCHEMA).isNotNull();
      JsonNode values = JsonMapper.builder().build().readTree(in).at(pointer);
      assertThat(values.isArray()).as(pointer).isTrue();
      return values.valueStream().map(JsonNode::asString).toList();
    }
  }
}
