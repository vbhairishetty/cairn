package app.cairn.extract.internal;

import app.cairn.extract.RawCell;
import app.cairn.extract.RawCells;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes every raw cell under the writers' lock, taken exclusively. Delete-everything removes and
 * commits the document rows first, so a writer that starts later finds its document gone and writes
 * nothing, and the exclusive lock waits for every writer that already holds the shared one.
 */
@Service
class DefaultRawCells implements RawCells {

  private static final Duration LOCK_WAIT = Duration.ofSeconds(30);
  private static final String LOCK_NOT_AVAILABLE = "55P03";

  private final RawCellRepository cells;
  private final TransactionTemplate outsideAnyTransaction;
  private final TransactionTemplate readCommitted;
  private final Duration lockWait;

  @Autowired
  DefaultRawCells(RawCellRepository cells, PlatformTransactionManager transactions) {
    this(cells, transactions, LOCK_WAIT);
  }

  /** For tests: a shorter lock wait. */
  DefaultRawCells(
      RawCellRepository cells, PlatformTransactionManager transactions, Duration lockWait) {
    this.cells = cells;
    this.lockWait = lockWait;
    this.outsideAnyTransaction = new TransactionTemplate(transactions);
    outsideAnyTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NEVER);
    this.readCommitted = new TransactionTemplate(transactions);
    readCommitted.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  /**
   * {@inheritDoc}
   *
   * <p>Refuses to run inside a caller's transaction: under repeatable read a snapshot taken before
   * the lock wait would hide cells a writer committed meanwhile. Fails with a fixed-message {@link
   * ExtractionException} when a writer holds the lock past 30 seconds.
   */
  @Override
  public void deleteAll() {
    outsideAnyTransaction.executeWithoutResult(outer ->
        readCommitted.executeWithoutResult(tx -> {
          cells.limitLockWait(lockWait);
          try {
            cells.lockWritersExclusive();
          } catch (DataAccessException e) {
            if (isLockTimeout(e)) {
              // The cause is dropped: its message holds SQL.
              throw new ExtractionException("raw cells are busy");
            }
            throw e;
          }
          cells.deleteAll();
        }));
  }

  // 55P03 is Postgres's lock_not_available, raised when lock_timeout runs out.
  private static boolean isLockTimeout(DataAccessException e) {
    return e.getMostSpecificCause() instanceof SQLException sql
        && LOCK_NOT_AVAILABLE.equals(sql.getSQLState());
  }

  /** {@inheritDoc} Reads under REQUIRED, so a caller's transaction and its writes are joined. */
  @Override
  @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
  public List<RawCell> forDocument(UUID documentId) {
    return cells.findByDocument(documentId);
  }
}
