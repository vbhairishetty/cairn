package app.cairn.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.common.Network;
import app.cairn.common.Service;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Criterion 1: the usage of the low, expected and high scenarios. */
class ScenarioUsageTest {

  private static final UsageProfile WORKED =
      new UsageProfile(Map.of(Service.PRIMARY_CARE, 5, Service.ER_FACILITY, 0));

  @Test
  void lowHalvesEachCountRoundedDownAndKeepsZeroEntries() {
    UsageProfile low = CostEngine.scenarioUsage(Scenario.LOW, WORKED);

    assertThat(low.counts())
        .containsExactly(Map.entry(Service.PRIMARY_CARE, 2), Map.entry(Service.ER_FACILITY, 0));
  }

  @Test
  void highDoublesEachCountAndAddsOneEmergencyRoomVisit() {
    UsageProfile high = CostEngine.scenarioUsage(Scenario.HIGH, WORKED);

    assertThat(high.counts())
        .containsExactly(
            Map.entry(Service.PRIMARY_CARE, 10),
            Map.entry(Service.ER_FACILITY, 1),
            Map.entry(Service.ER_PHYSICIAN, 1));
  }

  @Test
  void highOfAnEmptyProfileIsOneEmergencyRoomVisit() {
    UsageProfile high = CostEngine.scenarioUsage(Scenario.HIGH, new UsageProfile(Map.of()));

    assertThat(high.counts())
        .containsExactly(Map.entry(Service.ER_FACILITY, 1), Map.entry(Service.ER_PHYSICIAN, 1));
  }

  @Test
  void highKeepsZeroEntries() {
    UsageProfile high =
        CostEngine.scenarioUsage(Scenario.HIGH, new UsageProfile(Map.of(Service.IMAGING, 0)));

    assertThat(high.counts())
        .containsExactly(
            Map.entry(Service.IMAGING, 0),
            Map.entry(Service.ER_FACILITY, 1),
            Map.entry(Service.ER_PHYSICIAN, 1));
  }

  @Test
  void lowOfAnEmptyProfileIsEmpty() {
    UsageProfile low = CostEngine.scenarioUsage(Scenario.LOW, new UsageProfile(Map.of()));

    assertThat(low.counts()).isEmpty();
  }

  @Test
  void lowRoundsOneDownToZero() {
    UsageProfile low =
        CostEngine.scenarioUsage(Scenario.LOW, new UsageProfile(Map.of(Service.IMAGING, 1)));

    assertThat(low.counts()).containsExactly(Map.entry(Service.IMAGING, 0));
  }

  @Test
  void expectedIsTheProfile() {
    UsageProfile expected = CostEngine.scenarioUsage(Scenario.EXPECTED, WORKED);

    assertThat(expected).isEqualTo(WORKED);
  }

  @ParameterizedTest
  @EnumSource(Scenario.class)
  void everyScenarioKeepsTheNetwork(Scenario scenario) {
    UsageProfile profile = new UsageProfile(Map.of(Service.SPECIALIST, 3), Network.OUT_OF_NETWORK);

    UsageProfile usage = CostEngine.scenarioUsage(scenario, profile);

    assertThat(usage.network()).isEqualTo(Network.OUT_OF_NETWORK);
  }

  @Test
  void anExpectedCountOfOneThousandGivesHighTwoThousandAndOne() {
    UsageProfile profile =
        new UsageProfile(
            Map.of(Service.ER_FACILITY, 1000, Service.ER_PHYSICIAN, 1000, Service.IMAGING, 1000));

    UsageProfile high = CostEngine.scenarioUsage(Scenario.HIGH, profile);

    assertThat(high.counts())
        .containsExactly(
            Map.entry(Service.IMAGING, 2000),
            Map.entry(Service.ER_FACILITY, 2001),
            Map.entry(Service.ER_PHYSICIAN, 2001));
  }

  @ParameterizedTest
  @EnumSource(Scenario.class)
  void anExpectedCountAboveOneThousandIsRejectedForEveryScenario(Scenario scenario) {
    UsageProfile profile = new UsageProfile(Map.of(Service.PRIMARY_CARE, 2, Service.IMAGING, 1001));

    assertThatThrownBy(() -> CostEngine.scenarioUsage(scenario, profile))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("expected counts must be at most 1000");
  }

  @Test
  void aNullScenarioIsRejected() {
    assertThatThrownBy(() -> CostEngine.scenarioUsage(null, WORKED))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("scenario must not be null");
  }

  @ParameterizedTest
  @EnumSource(Scenario.class)
  void aNullProfileIsRejected(Scenario scenario) {
    assertThatThrownBy(() -> CostEngine.scenarioUsage(scenario, null))
        .isInstanceOf(EngineInputException.class)
        .hasMessage("expected usage must not be null");
  }
}
