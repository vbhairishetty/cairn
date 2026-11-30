package app.cairn.jobs.internal;

import app.cairn.jobs.JobHandler;
import app.cairn.jobs.JobOutcome;
import app.cairn.jobs.JobType;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/** Extract handler whose behavior each test sets, and which counts its calls per document. */
final class ScriptedJobHandler implements JobHandler {

  private final AtomicReference<Function<UUID, JobOutcome>> behavior = new AtomicReference<>();
  private final ConcurrentHashMap<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();

  ScriptedJobHandler() {
    reset();
  }

  void reset() {
    behavior.set(documentId -> JobOutcome.success());
    calls.clear();
  }

  void willDo(Function<UUID, JobOutcome> next) {
    behavior.set(next);
  }

  void willReturn(JobOutcome outcome) {
    behavior.set(documentId -> outcome);
  }

  void willThrow(RuntimeException exception) {
    behavior.set(documentId -> {
      throw exception;
    });
  }

  int calls(UUID documentId) {
    AtomicInteger count = calls.get(documentId);
    return count == null ? 0 : count.get();
  }

  @Override
  public JobType type() {
    return JobType.EXTRACT;
  }

  @Override
  public JobOutcome handle(UUID documentId) {
    calls.computeIfAbsent(documentId, id -> new AtomicInteger()).incrementAndGet();
    return behavior.get().apply(documentId);
  }
}
