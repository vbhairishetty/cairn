package app.cairn.normalize.internal;

import app.cairn.normalize.NormalizedPlans;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Deletes plans; the foreign keys cascade to the rows under them. */
@Service
class JdbcNormalizedPlans implements NormalizedPlans {

  private final JdbcClient jdbc;
  private final TransactionTemplate outsideAnyTransaction;
  private final TransactionTemplate readCommitted;

  JdbcNormalizedPlans(JdbcClient jdbc, PlatformTransactionManager transactions) {
    this.jdbc = jdbc;
    this.outsideAnyTransaction = new TransactionTemplate(transactions);
    outsideAnyTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NEVER);
    this.readCommitted = new TransactionTemplate(transactions);
    readCommitted.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  // Same shape as RawCells.deleteAll: its own READ COMMITTED transaction, so the delete sees every
  // row committed so far, and no caller transaction.
  @Override
  public void deleteAll() {
    outsideAnyTransaction.executeWithoutResult(outer ->
        readCommitted.executeWithoutResult(tx -> jdbc.sql("delete from normalize.plan").update()));
  }
}
