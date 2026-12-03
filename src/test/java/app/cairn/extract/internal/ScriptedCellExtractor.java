package app.cairn.extract.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Extractor whose result each test sets. Records the bytes it was given, its call count, and
 * whether a transaction was open while it ran.
 */
public final class ScriptedCellExtractor implements CellExtractor {

  /** What one call does. */
  @FunctionalInterface
  interface Script {
    ExtractionResult run(UUID documentId, byte[] pdf);
  }

  private final AtomicReference<Script> script = new AtomicReference<>();
  private final AtomicInteger calls = new AtomicInteger();
  private final AtomicReference<byte[]> lastBytes = new AtomicReference<>();
  private final AtomicReference<Boolean> transactionSeen = new AtomicReference<>();

  ScriptedCellExtractor() {
    reset();
  }

  /** Back to returning one fake cell. */
  public void reset() {
    returnOneCell("FAKE-CELL-TEXT-0001");
    calls.set(0);
    lastBytes.set(null);
    transactionSeen.set(null);
  }

  /** Each call throws an exception whose message is the given text. */
  public void throwWith(String message) {
    script.set((id, pdf) -> {
      throw new IllegalStateException(message);
    });
  }

  /** Each call returns one valid cell with the given text. */
  public void returnOneCell(String text) {
    willReturn(new ExtractionResult.Cells(List.of(TestCells.cell(1, 0, 0, text))));
  }

  void willReturn(ExtractionResult result) {
    script.set((id, pdf) -> result);
  }

  void willDo(Script next) {
    script.set(next);
  }

  int calls() {
    return calls.get();
  }

  byte[] lastBytes() {
    return lastBytes.get();
  }

  Boolean transactionSeen() {
    return transactionSeen.get();
  }

  @Override
  public ExtractionResult extract(UUID documentId, InputStream pdf) {
    calls.incrementAndGet();
    transactionSeen.set(TransactionSynchronizationManager.isActualTransactionActive());
    byte[] bytes;
    try {
      bytes = pdf.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    lastBytes.set(bytes);
    return script.get().run(documentId, bytes);
  }
}
