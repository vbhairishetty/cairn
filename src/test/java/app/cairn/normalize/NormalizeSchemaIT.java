package app.cairn.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** Criterion 3: the columns, checks, unique keys and cascades of the normalize plan tables. */
@SpringBootTest(classes = CairnApplication.class)
@Import(TestcontainersConfiguration.class)
@Transactional
class NormalizeSchemaIT {

  private static final List<String> SERVICES =
      List.of(
          "primary_care",
          "specialist",
          "preventive",
          "diagnostic_test",
          "imaging",
          "generic_rx",
          "preferred_brand_rx",
          "non_preferred_brand_rx",
          "specialty_rx",
          "outpatient_facility",
          "outpatient_physician",
          "er_facility",
          "er_physician",
          "emergency_transport",
          "urgent_care",
          "hospital_facility",
          "hospital_physician",
          "mental_health_outpatient",
          "mental_health_inpatient",
          "prenatal_postnatal_office",
          "childbirth_professional",
          "childbirth_facility",
          "home_health",
          "rehabilitation",
          "habilitation",
          "skilled_nursing",
          "durable_medical_equipment",
          "hospice",
          "child_eye_exam",
          "child_glasses",
          "child_dental_checkup",
          "dental_preventive",
          "dental_basic",
          "dental_major",
          "vision_exam",
          "vision_lenses");

  @Autowired private JdbcClient jdbc;

  @Test
  void planHasTheDesignColumns() {
    assertThat(columns("plan"))
        .containsExactly(
            "id uuid NO",
            "document_id uuid YES",
            "kind text NO",
            "insurer text YES",
            "name text YES",
            "plan_type text YES",
            "plan_year integer YES",
            "coverage_start date YES",
            "coverage_end date YES",
            "premium_per_paycheck numeric(12,2) YES",
            "paychecks_per_year smallint YES",
            "employer_hsa_contribution numeric(12,2) NO",
            "copays_exempt_from_deductible boolean NO",
            "copay_exemption_cell_id uuid YES");
  }

  @Test
  void costRuleHasTheDesignColumns() {
    assertThat(columns("cost_rule"))
        .containsExactly(
            "id uuid NO",
            "plan_id uuid NO",
            "service text NO",
            "network text NO",
            "type text NO",
            "copay numeric(12,2) YES",
            "coinsurance_rate numeric(5,4) YES",
            "deductible_applies boolean YES",
            "limits_note text YES",
            "limits_note_cell_id uuid YES",
            "unparsed_reason text YES",
            "source_cell_id uuid YES",
            "confidence numeric(3,2) NO",
            "status text NO");
  }

  @Test
  void planNotPrintedHasTheDesignColumns() {
    assertThat(columns("plan_not_printed"))
        .containsExactly("plan_id uuid NO", "service text NO", "source_cell_id uuid NO");
  }

  @Test
  void planIssueHasTheDesignColumns() {
    assertThat(columns("plan_issue"))
        .containsExactly("id uuid NO", "plan_id uuid NO", "reason_code text NO", "page integer NO");
  }

  @Test
  void planDefaultsAreNoHsaContributionAndNoExemption() {
    UUID plan = plan();

    var row =
        jdbc.sql(
                "select employer_hsa_contribution::text, copays_exempt_from_deductible"
                    + " from normalize.plan where id = :id")
            .param("id", plan)
            .query((rs, n) -> rs.getString(1) + " " + rs.getBoolean(2))
            .single();

    assertThat(row).isEqualTo("0.00 false");
  }

  @ParameterizedTest
  @ValueSource(strings = {"medical", "dental", "vision"})
  void planAcceptsEachKind(String kind) {
    insertPlan(UUID.randomUUID(), null, kind, null, null);

    assertThat(count("plan")).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"brochure", "MEDICAL", ""})
  void planRejectsAnUnknownKind(String kind) {
    assertThatThrownBy(() -> insertPlan(UUID.randomUUID(), null, kind, null, null))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"HMO", "PPO", "EPO", "POS", "HDHP"})
  void planAcceptsEachPlanType(String type) {
    insertPlan(UUID.randomUUID(), null, "medical", type, null);

    assertThat(count("plan")).isEqualTo(1);
  }

  @Test
  void planRejectsAnUnknownPlanType() {
    assertThatThrownBy(() -> insertPlan(UUID.randomUUID(), null, "medical", "ppo", null))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {12, 24, 26, 52})
  void planAcceptsEachPaychecksPerYear(int paychecks) {
    insertPlan(UUID.randomUUID(), null, "medical", null, paychecks);

    assertThat(count("plan")).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 13, 365})
  void planRejectsOtherPaychecksPerYear(int paychecks) {
    assertThatThrownBy(() -> insertPlan(UUID.randomUUID(), null, "medical", null, paychecks))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void twoPlansCannotShareADocument() {
    UUID document = UUID.randomUUID();
    insertPlan(UUID.randomUUID(), document, "medical", null, null);

    assertThatThrownBy(() -> insertPlan(UUID.randomUUID(), document, "dental", null, null))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void manyPlansEnteredByHandHaveNoDocument() {
    insertPlan(UUID.randomUUID(), null, "medical", null, null);
    insertPlan(UUID.randomUUID(), null, "medical", null, null);

    assertThat(count("plan")).isEqualTo(2);
  }

  @Test
  void aCopayExemptionCellIsRejectedWhenCopaysAreNotExempt() {
    assertThatThrownBy(() ->
            jdbc.sql(
                    "insert into normalize.plan (id, kind, copays_exempt_from_deductible,"
                        + " copay_exemption_cell_id) values (:id, 'medical', false, :cell)")
                .param("id", UUID.randomUUID())
                .param("cell", UUID.randomUUID())
                .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void aCopayExemptionCellIsAcceptedWhenCopaysAreExempt() {
    jdbc.sql(
            "insert into normalize.plan (id, kind, copays_exempt_from_deductible,"
                + " copay_exemption_cell_id) values (:id, 'medical', true, :cell)")
        .param("id", UUID.randomUUID())
        .param("cell", UUID.randomUUID())
        .update();

    assertThat(count("plan")).isEqualTo(1);
  }

  @Test
  void copaysCanBeExemptWithoutACell() {
    jdbc.sql(
            "insert into normalize.plan (id, kind, copays_exempt_from_deductible)"
                + " values (:id, 'medical', true)")
        .param("id", UUID.randomUUID())
        .update();

    assertThat(count("plan")).isEqualTo(1);
  }

  @Test
  void costRuleAcceptsEachOfTheThirtySixServices() {
    UUID plan = plan();

    SERVICES.forEach(
        service -> insertRule(plan, service, "in_network", "free", "1.00", "extracted"));

    assertThat(SERVICES).hasSize(36);
    assertThat(count("cost_rule")).isEqualTo(36);
  }

  @ParameterizedTest
  @ValueSource(strings = {"dentist", "PRIMARY_CARE", "er"})
  void costRuleRejectsAnUnknownService(String service) {
    UUID plan = plan();

    assertThatThrownBy(() -> insertRule(plan, service, "in_network", "free", "1.00", "extracted"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"in_network", "preferred", "out_of_network"})
  void costRuleAcceptsEachNetwork(String network) {
    insertRule(plan(), "specialist", network, "free", "1.00", "extracted");

    assertThat(count("cost_rule")).isEqualTo(1);
  }

  @Test
  void costRuleRejectsAnUnknownNetwork() {
    UUID plan = plan();

    assertThatThrownBy(() -> insertRule(plan, "specialist", "tier1", "free", "1.00", "extracted"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "copay",
        "coinsurance",
        "copay_plus_coinsurance",
        "free",
        "not_covered",
        "unparsed"
      })
  void costRuleAcceptsEachType(String type) {
    insertRule(plan(), "specialist", "in_network", type, "1.00", "extracted");

    assertThat(count("cost_rule")).isEqualTo(1);
  }

  @Test
  void costRuleRejectsAnUnknownType() {
    UUID plan = plan();

    assertThatThrownBy(
            () -> insertRule(plan, "specialist", "in_network", "flat", "1.00", "extracted"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"extracted", "user_confirmed", "user_corrected", "user_entered"})
  void costRuleAcceptsEachStatus(String status) {
    insertRule(plan(), "specialist", "in_network", "free", "1.00", status);

    assertThat(count("cost_rule")).isEqualTo(1);
  }

  @Test
  void costRuleRejectsAnUnknownStatus() {
    UUID plan = plan();

    assertThatThrownBy(
            () -> insertRule(plan, "specialist", "in_network", "free", "1.00", "pending"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void costRuleStatusDefaultsToExtracted() {
    UUID plan = plan();
    jdbc.sql(
            "insert into normalize.cost_rule (id, plan_id, service, network, type, confidence)"
                + " values (:id, :plan, 'specialist', 'in_network', 'free', 1)")
        .param("id", UUID.randomUUID())
        .param("plan", plan)
        .update();

    String status =
        jdbc.sql("select status from normalize.cost_rule where plan_id = :plan")
            .param("plan", plan)
            .query(String.class)
            .single();

    assertThat(status).isEqualTo("extracted");
  }

  @ParameterizedTest
  @ValueSource(strings = {"minimum_maximum", "extra_condition", "setting_split", "unknown_phrase"})
  void costRuleAcceptsEachUnparsedReason(String reason) {
    insertUnparsed(plan(), reason);

    assertThat(count("cost_rule")).isEqualTo(1);
  }

  @Test
  void costRuleRejectsAnUnknownUnparsedReason() {
    UUID plan = plan();

    assertThatThrownBy(() -> insertUnparsed(plan, "other"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "0.50", "1"})
  void costRuleAcceptsConfidenceFromZeroToOne(String confidence) {
    insertRule(plan(), "specialist", "in_network", "free", confidence, "extracted");

    assertThat(count("cost_rule")).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"-0.01", "1.01", "2"})
  void costRuleRejectsConfidenceOutsideZeroToOne(String confidence) {
    UUID plan = plan();

    assertThatThrownBy(
            () -> insertRule(plan, "specialist", "in_network", "free", confidence, "extracted"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void costRuleIsUniquePerPlanServiceAndNetwork() {
    UUID plan = plan();
    insertRule(plan, "specialist", "in_network", "free", "1.00", "extracted");

    assertThatThrownBy(
            () -> insertRule(plan, "specialist", "in_network", "copay", "1.00", "extracted"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void costRuleAllowsTheSameServiceOnAnotherNetworkOrPlan() {
    UUID plan = plan();
    insertRule(plan, "specialist", "in_network", "free", "1.00", "extracted");

    insertRule(plan, "specialist", "out_of_network", "free", "1.00", "extracted");
    insertRule(plan(), "specialist", "in_network", "free", "1.00", "extracted");

    assertThat(count("cost_rule")).isEqualTo(3);
  }

  @Test
  void costRuleNeedsAnExistingPlan() {
    assertThatThrownBy(() ->
            insertRule(UUID.randomUUID(), "specialist", "in_network", "free", "1.00", "extracted"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void costRuleKeepsFourDecimalsOfCoinsuranceRate() {
    UUID plan = plan();
    jdbc.sql(
            "insert into normalize.cost_rule (id, plan_id, service, network, type,"
                + " coinsurance_rate, confidence) values (:id, :plan, 'specialist', 'in_network',"
                + " 'coinsurance', 0.2000, 1)")
        .param("id", UUID.randomUUID())
        .param("plan", plan)
        .update();

    String rate =
        jdbc.sql("select coinsurance_rate::text from normalize.cost_rule where plan_id = :plan")
            .param("plan", plan)
            .query(String.class)
            .single();

    assertThat(rate).isEqualTo("0.2000");
  }

  @Test
  void planNotPrintedRejectsAnUnknownService() {
    UUID plan = plan();

    assertThatThrownBy(() -> insertNotPrinted(plan, "dentist"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void planNotPrintedAcceptsEachOfTheThirtySixServices() {
    UUID plan = plan();

    SERVICES.forEach(service -> insertNotPrinted(plan, service));

    assertThat(count("plan_not_printed")).isEqualTo(36);
  }

  @Test
  void planNotPrintedIsUniquePerPlanAndService() {
    UUID plan = plan();
    insertNotPrinted(plan, "er_physician");

    assertThatThrownBy(() -> insertNotPrinted(plan, "er_physician"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void planNotPrintedNeedsASourceCell() {
    UUID plan = plan();

    assertThatThrownBy(() ->
            jdbc.sql(
                    "insert into normalize.plan_not_printed (plan_id, service)"
                        + " values (:plan, 'er_physician')")
                .param("plan", plan)
                .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void planNotPrintedNeedsAnExistingPlan() {
    assertThatThrownBy(() -> insertNotPrinted(UUID.randomUUID(), "er_physician"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ambiguous_network_columns",
        "duplicate_service_row",
        "unmapped_service_row",
        "services_page_not_read"
      })
  void planIssueAcceptsEachReason(String reason) {
    insertIssue(plan(), reason, 2);

    assertThat(count("plan_issue")).isEqualTo(1);
  }

  @Test
  void planIssueRejectsAnUnknownReason() {
    UUID plan = plan();

    assertThatThrownBy(() -> insertIssue(plan, "bad_page", 2))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void planIssueIsUniquePerPlanReasonAndPage() {
    UUID plan = plan();
    insertIssue(plan, "duplicate_service_row", 2);

    assertThatThrownBy(() -> insertIssue(plan, "duplicate_service_row", 2))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void planIssueAllowsTheSameReasonOnAnotherPage() {
    UUID plan = plan();
    insertIssue(plan, "duplicate_service_row", 2);

    insertIssue(plan, "duplicate_service_row", 3);

    assertThat(count("plan_issue")).isEqualTo(2);
  }

  @Test
  void planIssueNeedsAnExistingPlan() {
    assertThatThrownBy(() -> insertIssue(UUID.randomUUID(), "duplicate_service_row", 2))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void deletingAPlanDeletesItsRulesNotPrintedServicesAndIssues() {
    UUID plan = plan();
    UUID other = plan();
    insertRule(plan, "specialist", "in_network", "free", "1.00", "extracted");
    insertNotPrinted(plan, "er_physician");
    insertIssue(plan, "duplicate_service_row", 2);
    insertRule(other, "specialist", "in_network", "free", "1.00", "extracted");

    jdbc.sql("delete from normalize.plan where id = :id").param("id", plan).update();

    assertThat(count("plan")).isEqualTo(1);
    assertThat(count("cost_rule")).isEqualTo(1);
    assertThat(count("plan_not_printed")).isZero();
    assertThat(count("plan_issue")).isZero();
  }

  @ParameterizedTest
  @CsvSource({"plan", "cost_rule", "plan_not_printed", "plan_issue"})
  void everyTableLivesInTheNormalizeSchema(String table) {
    assertThat(columns(table)).isNotEmpty();
  }

  private List<String> columns(String table) {
    return jdbc.sql(
            """
            select column_name || ' ' || data_type
              || case when numeric_precision is not null and data_type = 'numeric'
                   then '(' || numeric_precision || ',' || numeric_scale || ')' else '' end
              || ' ' || is_nullable
            from information_schema.columns
            where table_schema = 'normalize' and table_name = :table
            order by ordinal_position
            """)
        .param("table", table)
        .query(String.class)
        .list();
  }

  private int count(String table) {
    return jdbc.sql("select count(*) from normalize." + table).query(Integer.class).single();
  }

  private UUID plan() {
    UUID id = UUID.randomUUID();
    insertPlan(id, null, "medical", null, null);
    return id;
  }

  private void insertPlan(UUID id, UUID document, String kind, String type, Integer paychecks) {
    jdbc.sql(
            "insert into normalize.plan (id, document_id, kind, plan_type, paychecks_per_year)"
                + " values (:id, :document, :kind, :type, :paychecks)")
        .param("id", id)
        .param("document", document)
        .param("kind", kind)
        .param("type", type)
        .param("paychecks", paychecks)
        .update();
  }

  private void insertRule(
      UUID plan, String service, String network, String type, String confidence, String status) {
    jdbc.sql(
            "insert into normalize.cost_rule (id, plan_id, service, network, type, confidence,"
                + " status) values (:id, :plan, :service, :network, :type,"
                + " cast(:confidence as numeric), :status)")
        .param("id", UUID.randomUUID())
        .param("plan", plan)
        .param("service", service)
        .param("network", network)
        .param("type", type)
        .param("confidence", confidence)
        .param("status", status)
        .update();
  }

  private void insertUnparsed(UUID plan, String reason) {
    jdbc.sql(
            "insert into normalize.cost_rule (id, plan_id, service, network, type,"
                + " unparsed_reason, confidence) values (:id, :plan, 'specialist', 'in_network',"
                + " 'unparsed', :reason, 0)")
        .param("id", UUID.randomUUID())
        .param("plan", plan)
        .param("reason", reason)
        .update();
  }

  private void insertNotPrinted(UUID plan, String service) {
    jdbc.sql(
            "insert into normalize.plan_not_printed (plan_id, service, source_cell_id)"
                + " values (:plan, :service, :cell)")
        .param("plan", plan)
        .param("service", service)
        .param("cell", UUID.randomUUID())
        .update();
  }

  private void insertIssue(UUID plan, String reason, int page) {
    jdbc.sql(
            "insert into normalize.plan_issue (id, plan_id, reason_code, page)"
                + " values (:id, :plan, :reason, :page)")
        .param("id", UUID.randomUUID())
        .param("plan", plan)
        .param("reason", reason)
        .param("page", page)
        .update();
  }
}
