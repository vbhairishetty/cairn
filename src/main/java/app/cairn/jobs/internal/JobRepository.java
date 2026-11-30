package app.cairn.jobs.internal;

import app.cairn.jobs.JobErrorCode;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.JobView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL for {@code jobs.job}. Every statement is a single atomic update, so no transaction spans the
 * handler. Updates after a claim are fenced on the claim's worker and lock time, so a worker that
 * lost its lease cannot overwrite the new holder.
 */
@Repository
public class JobRepository {

  private final JdbcClient jdbc;

  JobRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Inserts a queued job unless one exists for the pair; returns true when it inserted. */
  public boolean insertIfAbsent(UUID id, JobType type, UUID documentId, Instant now) {
    return jdbc.sql(
                """
                insert into jobs.job (id, type, document_id, status, attempts, next_run_at,
                  created_at, updated_at)
                values (:id, :type, :documentId, 'queued', 0, :now, :now, :now)
                on conflict (type, document_id) do nothing
                """)
            .param("id", id)
            .param("type", type.code())
            .param("documentId", documentId)
            .param("now", timestamp(now))
            .update()
        == 1;
  }

  public Optional<UUID> findId(JobType type, UUID documentId) {
    return jdbc.sql("select id from jobs.job where type = :type and document_id = :documentId")
        .param("type", type.code())
        .param("documentId", documentId)
        .query(UUID.class)
        .optional();
  }

  /** Claims the oldest due job of the given types, skipping rows another worker has locked. */
  public Optional<ClaimedJob> claimNext(String workerId, Instant now, Set<JobType> types) {
    if (types.isEmpty()) {
      return Optional.empty();
    }
    return jdbc.sql(
            """
            update jobs.job
            set status = 'running', attempts = attempts + 1, locked_at = :now,
              locked_by = :workerId, updated_at = :now
            where status = 'queued' and id = (
              select id from jobs.job
              where status = 'queued' and next_run_at <= :now and type in (:types)
              order by next_run_at, created_at
              limit 1
              for update skip locked)
            returning id, type, document_id, attempts, locked_by, locked_at
            """)
        .param("now", timestamp(now))
        .param("workerId", workerId)
        .param("types", types.stream().map(JobType::code).toList())
        .query((rs, n) -> claimed(rs))
        .optional();
  }

  /**
   * Takes back running jobs whose lock is older than the cutoff. A job with attempts left is queued
   * to run now; one on its last attempt fails. Both record {@code internal_error}.
   */
  public int recoverExpiredLeases(Instant now, Instant cutoff, int maxAttempts) {
    return jdbc.sql(
            """
            update jobs.job
            set status = case when attempts >= :maxAttempts then 'failed' else 'queued' end,
              next_run_at = :now, locked_at = null, locked_by = null,
              last_error_code = 'internal_error', updated_at = :now
            where status = 'running' and locked_at < :cutoff
            """)
        .param("maxAttempts", maxAttempts)
        .param("now", timestamp(now))
        .param("cutoff", timestamp(cutoff))
        .update();
  }

  public boolean markDone(ClaimedJob job, Instant now) {
    return jdbc.sql(
                """
                update jobs.job
                set status = 'done', locked_at = null, locked_by = null, last_error_code = null,
                  updated_at = :now
                where id = :id and status = 'running' and locked_by = :workerId
                  and locked_at = :lockedAt
                """)
            .param("now", timestamp(now))
            .params(fence(job))
            .update()
        == 1;
  }

  public boolean markRetry(ClaimedJob job, JobErrorCode code, Instant nextRunAt, Instant now) {
    return jdbc.sql(
                """
                update jobs.job
                set status = 'queued', next_run_at = :nextRunAt, locked_at = null,
                  locked_by = null, last_error_code = :code, updated_at = :now
                where id = :id and status = 'running' and locked_by = :workerId
                  and locked_at = :lockedAt
                """)
            .param("nextRunAt", timestamp(nextRunAt))
            .param("code", code.code())
            .param("now", timestamp(now))
            .params(fence(job))
            .update()
        == 1;
  }

  public boolean markFailed(ClaimedJob job, JobErrorCode code, Instant now) {
    return jdbc.sql(
                """
                update jobs.job
                set status = 'failed', locked_at = null, locked_by = null,
                  last_error_code = :code, updated_at = :now
                where id = :id and status = 'running' and locked_by = :workerId
                  and locked_at = :lockedAt
                """)
            .param("code", code.code())
            .param("now", timestamp(now))
            .params(fence(job))
            .update()
        == 1;
  }

  /** Puts a claimed job back in the queue without charging the attempt, for a worker stop. */
  public boolean release(ClaimedJob job, Instant now) {
    return jdbc.sql(
                """
                update jobs.job
                set status = 'queued', attempts = attempts - 1, next_run_at = :now,
                  locked_at = null, locked_by = null, updated_at = :now
                where id = :id and status = 'running' and locked_by = :workerId
                  and locked_at = :lockedAt
                """)
            .param("now", timestamp(now))
            .params(fence(job))
            .update()
        == 1;
  }

  /** Queues a job that is not running with attempts reset; returns false if none was changed. */
  public boolean requeue(UUID id, Instant now) {
    return jdbc.sql(
                """
                update jobs.job
                set status = 'queued', attempts = 0, next_run_at = :now, locked_at = null,
                  locked_by = null, last_error_code = null, updated_at = :now
                where id = :id and status <> 'running'
                """)
            .param("id", id)
            .param("now", timestamp(now))
            .update()
        == 1;
  }

  public Optional<JobView> find(UUID id) {
    return jdbc.sql(
            """
            select id, type, document_id, status, attempts, last_error_code
            from jobs.job where id = :id
            """)
        .param("id", id)
        .query((rs, n) -> view(rs))
        .optional();
  }

  private static Map<String, Object> fence(ClaimedJob job) {
    return Map.of(
        "id", job.id(), "workerId", job.workerId(), "lockedAt", timestamp(job.lockedAt()));
  }

  private static ClaimedJob claimed(ResultSet rs) throws SQLException {
    return new ClaimedJob(
        rs.getObject("id", UUID.class),
        JobType.fromCode(rs.getString("type")),
        rs.getObject("document_id", UUID.class),
        rs.getInt("attempts"),
        rs.getString("locked_by"),
        rs.getObject("locked_at", OffsetDateTime.class).toInstant());
  }

  private static JobView view(ResultSet rs) throws SQLException {
    String errorCode = rs.getString("last_error_code");
    return new JobView(
        rs.getObject("id", UUID.class),
        JobType.fromCode(rs.getString("type")),
        rs.getObject("document_id", UUID.class),
        JobStatus.fromCode(rs.getString("status")),
        rs.getInt("attempts"),
        errorCode == null ? null : JobErrorCode.fromCode(errorCode));
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
