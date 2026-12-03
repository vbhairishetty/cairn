package app.cairn.extract.internal;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Holds the extract writers' advisory lock {@code (WRITERS_LOCK_NAMESPACE, 0)} in its own
 * transaction on its own thread until closed, as delete-everything or a writer would.
 */
final class AdvisoryLockHolder implements AutoCloseable {

  private final ExecutorService thread = Executors.newSingleThreadExecutor();
  private final CountDownLatch held = new CountDownLatch(1);
  private final CountDownLatch release = new CountDownLatch(1);
  private final Future<?> holding;

  private AdvisoryLockHolder(JdbcClient jdbc, PlatformTransactionManager transactions, String fn)
      throws InterruptedException {
    holding =
        thread.submit(() ->
            new TransactionTemplate(transactions)
                .executeWithoutResult(status -> {
                  jdbc.sql("select " + fn + "(:namespace, 0)")
                      .param("namespace", RawCellRepository.WRITERS_LOCK_NAMESPACE)
                      .query()
                      .listOfRows();
                  held.countDown();
                  awaitRelease();
                }));
    if (!held.await(30, TimeUnit.SECONDS)) {
      throw new IllegalStateException("lock not taken");
    }
  }

  /** Holds the lock exclusively, as {@code RawCells.deleteAll()} does. */
  static AdvisoryLockHolder exclusive(JdbcClient jdbc, PlatformTransactionManager transactions)
      throws InterruptedException {
    return new AdvisoryLockHolder(jdbc, transactions, "pg_advisory_xact_lock");
  }

  /** Holds the lock shared, as a writer does. */
  static AdvisoryLockHolder shared(JdbcClient jdbc, PlatformTransactionManager transactions)
      throws InterruptedException {
    return new AdvisoryLockHolder(jdbc, transactions, "pg_advisory_xact_lock_shared");
  }

  /** Commits the holding transaction, which releases the lock, and waits for it. */
  @Override
  public void close() throws Exception {
    release.countDown();
    try {
      holding.get(30, TimeUnit.SECONDS);
    } finally {
      thread.shutdown();
    }
  }

  private void awaitRelease() {
    try {
      if (!release.await(60, TimeUnit.SECONDS)) {
        throw new IllegalStateException("not released");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrupted");
    }
  }
}
