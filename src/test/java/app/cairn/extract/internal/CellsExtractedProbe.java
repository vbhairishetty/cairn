package app.cairn.extract.internal;

import app.cairn.extract.CellsExtracted;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A synchronous {@link CellsExtracted} listener. Records what it saw inside the publishing
 * transaction, then runs the step the test set (block, throw, query).
 */
public final class CellsExtractedProbe {

  /** One event as the listener saw it. */
  record Seen(UUID documentId, int rowsVisible, boolean transactionActive) {}

  private final JdbcClient jdbc;
  private final List<Seen> seen = new CopyOnWriteArrayList<>();
  private final AtomicReference<Consumer<CellsExtracted>> step = new AtomicReference<>();

  CellsExtractedProbe(JdbcClient jdbc) {
    this.jdbc = jdbc;
    reset();
  }

  /** Forgets what it saw and stops doing anything extra. */
  public void reset() {
    seen.clear();
    step.set(event -> {});
  }

  /** Each event throws an exception whose message is the given text. */
  public void throwWith(String message) {
    step.set(event -> {
      throw new IllegalStateException(message);
    });
  }

  void willDo(Consumer<CellsExtracted> next) {
    step.set(next);
  }

  List<Seen> seen() {
    return List.copyOf(seen);
  }

  @EventListener
  public void on(CellsExtracted event) {
    int rows =
        jdbc.sql("select count(*) from extract.raw_cell where document_id = :id")
            .param("id", event.documentId())
            .query(Integer.class)
            .single();
    seen.add(
        new Seen(
            event.documentId(),
            rows,
            TransactionSynchronizationManager.isActualTransactionActive()));
    step.get().accept(event);
  }
}
