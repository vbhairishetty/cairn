package app.cairn.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Criterion 4: deleteAll removes every plan row and, by cascade, the rows under it, and refuses to
 * run inside a caller's transaction.
 */
@SpringBootTest(classes = CairnApplication.class)
@Import(TestcontainersConfiguration.class)
class NormalizedPlansDeleteIT {

  private static final List<String> TABLES =
      List.of("plan", "cost_rule", "plan_not_printed", "plan_issue");

  @Autowired private NormalizedPlans plans;
  @Autowired private JdbcClient jdbc;
  @Autowired private PlatformTransactionManager transactions;

  @AfterEach
  void clean() {
    jdbc.sql("delete from normalize.plan").update();
  }

  @Test
  void deleteAllRemovesEveryPlanAndEverythingUnderIt() {
    seedPlan();
    seedPlan();

    plans.deleteAll();

    assertThat(TABLES).allSatisfy(table -> assertThat(count(table)).isZero());
  }

  @Test
  void deleteAllOnEmptyTablesDoesNothing() {
    plans.deleteAll();

    assertThat(count("plan")).isZero();
  }

  @Test
  void deleteAllInsideAnOuterTransactionIsRefusedAndDeletesNothing() {
    seedPlan();

    assertThatThrownBy(() ->
            new TransactionTemplate(transactions).executeWithoutResult(tx -> plans.deleteAll()))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(count("plan")).isEqualTo(1);
  }

  private void seedPlan() {
    UUID plan = UUID.randomUUID();
    jdbc.sql("insert into normalize.plan (id, kind) values (:id, 'medical')")
        .param("id", plan)
        .update();
    jdbc.sql(
            "insert into normalize.cost_rule (id, plan_id, service, network, type, confidence)"
                + " values (:id, :plan, 'specialist', 'in_network', 'free', 1)")
        .param("id", UUID.randomUUID())
        .param("plan", plan)
        .update();
    jdbc.sql(
            "insert into normalize.plan_not_printed (plan_id, service, source_cell_id)"
                + " values (:plan, 'er_physician', :cell)")
        .param("plan", plan)
        .param("cell", UUID.randomUUID())
        .update();
    jdbc.sql(
            "insert into normalize.plan_issue (id, plan_id, reason_code, page)"
                + " values (:id, :plan, 'duplicate_service_row', 2)")
        .param("id", UUID.randomUUID())
        .param("plan", plan)
        .update();
  }

  private int count(String table) {
    return jdbc.sql("select count(*) from normalize." + table).query(Integer.class).single();
  }
}
