package app.cairn.jobs.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Raw columns of one {@code jobs.job} row, read directly for assertions. */
record JobRow(
    String status,
    int attempts,
    Instant nextRunAt,
    Instant lockedAt,
    String lockedBy,
    String lastErrorCode) {

  static JobRow read(JdbcClient jdbc, UUID id) {
    return jdbc.sql(
            """
            select status, attempts, next_run_at, locked_at, locked_by, last_error_code
            from jobs.job where id = :id
            """)
        .param("id", id)
        .query((rs, n) -> map(rs))
        .single();
  }

  private static JobRow map(ResultSet rs) throws SQLException {
    return new JobRow(
        rs.getString("status"),
        rs.getInt("attempts"),
        instant(rs, "next_run_at"),
        instant(rs, "locked_at"),
        rs.getString("locked_by"),
        rs.getString("last_error_code"));
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}
