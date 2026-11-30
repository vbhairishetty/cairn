package app.cairn.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(classes = CairnApplication.class)
@Import(TestcontainersConfiguration.class)
@Transactional
class JobSchemaIT {

  @Autowired private JdbcClient jdbc;

  @Test
  void migrationCreatesJobTable() {
    List<String> columns =
        jdbc.sql(
                """
                select column_name || ' ' || data_type
                from information_schema.columns
                where table_schema = 'jobs' and table_name = 'job'
                order by ordinal_position
                """)
            .query(String.class)
            .list();

    assertThat(columns)
        .containsExactly(
            "id uuid",
            "type text",
            "document_id uuid",
            "status text",
            "attempts integer",
            "next_run_at timestamp with time zone",
            "locked_at timestamp with time zone",
            "locked_by text",
            "last_error_code text",
            "created_at timestamp with time zone",
            "updated_at timestamp with time zone");
  }

  @Test
  void statusAndNextRunAtAreIndexed() {
    String definition =
        jdbc.sql(
                """
                select indexdef from pg_indexes
                where schemaname = 'jobs' and indexname = 'job_status_next_run_at_idx'
                """)
            .query(String.class)
            .single();

    assertThat(definition).contains("(status, next_run_at)");
  }

  @Test
  void secondJobForTheSameTypeAndDocumentIsRejected() {
    UUID document = UUID.randomUUID();
    insert(document, "queued", null, null, null);

    assertThatThrownBy(() -> insert(document, "queued", null, null, null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("job_type_document_id_key");
  }

  @Test
  void errorTextThatIsNotAKnownCodeIsRejected() {
    assertThatThrownBy(
            () -> insert(UUID.randomUUID(), "failed", null, null, "PDF said: member 123"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("job_last_error_code_check");
  }

  @Test
  void runningJobWithoutALeaseIsRejected() {
    assertThatThrownBy(() -> insert(UUID.randomUUID(), "running", null, null, null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("job_lease_matches_status");
  }

  @Test
  void queuedJobWithALeaseIsRejected() {
    assertThatThrownBy(() -> insert(UUID.randomUUID(), "queued", "now", "worker-x", null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("job_lease_matches_status");
  }

  @Test
  void unknownStatusIsRejected() {
    assertThatThrownBy(() -> insert(UUID.randomUUID(), "paused", null, null, null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("job_status_check");
  }

  private void insert(
      UUID document, String status, String lockedAt, String lockedBy, String errorCode) {
    jdbc.sql(
            """
            insert into jobs.job (id, type, document_id, status, attempts, next_run_at,
              locked_at, locked_by, last_error_code, created_at, updated_at)
            values (:id, 'extract', :document, :status, 0, now(),
              cast(:lockedAt as timestamptz), :lockedBy, :errorCode, now(), now())
            """)
        .param("id", UUID.randomUUID())
        .param("document", document)
        .param("status", status)
        .param("lockedAt", lockedAt)
        .param("lockedBy", lockedBy)
        .param("errorCode", errorCode)
        .update();
  }
}
