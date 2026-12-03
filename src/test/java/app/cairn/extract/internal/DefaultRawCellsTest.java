package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Only a lock timeout (SQLSTATE 55P03) becomes "raw cells are busy"; other errors pass through. */
class DefaultRawCellsTest {

  @Test
  void lockTimeoutBecomesRawCellsAreBusyWithoutACause() {
    FailingLockRepository repository = new FailingLockRepository(sqlError("55P03"));

    Throwable thrown = catchThrowable(() -> rawCells(repository).deleteAll());

    assertThat(thrown)
        .isInstanceOf(ExtractionException.class)
        .hasMessage("raw cells are busy")
        .hasNoCause();
    assertThat(repository.deleted).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"40P01", "57014"})
  void otherDatabaseErrorsAreRethrownUnchanged(String sqlState) {
    DataAccessException failure = sqlError(sqlState);
    FailingLockRepository repository = new FailingLockRepository(failure);

    Throwable thrown = catchThrowable(() -> rawCells(repository).deleteAll());

    assertThat(thrown).isSameAs(failure);
    assertThat(repository.deleted).isFalse();
  }

  private static DefaultRawCells rawCells(RawCellRepository repository) {
    return new DefaultRawCells(repository, new NoOpTransactions(), Duration.ofMillis(200));
  }

  private static DataAccessException sqlError(String sqlState) {
    return new UncategorizedSQLException(
        "lock", "select pg_advisory_xact_lock(?, 0)", new SQLException("synthetic", sqlState));
  }

  /** Fails on the exclusive lock with the given error; records whether it deleted. */
  private static final class FailingLockRepository extends RawCellRepository {
    private final DataAccessException failure;
    boolean deleted;

    FailingLockRepository(DataAccessException failure) {
      super(new JdbcTemplate());
      this.failure = failure;
    }

    @Override
    void limitLockWait(Duration wait) {}

    @Override
    void lockWritersExclusive() {
      throw failure;
    }

    @Override
    void deleteAll() {
      deleted = true;
    }
  }

  /** Runs the callback without a database; the error mapping is what is under test. */
  private static final class NoOpTransactions implements PlatformTransactionManager {
    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition) {
      return new SimpleTransactionStatus();
    }

    @Override
    public void commit(TransactionStatus status) {}

    @Override
    public void rollback(TransactionStatus status) {}
  }
}
