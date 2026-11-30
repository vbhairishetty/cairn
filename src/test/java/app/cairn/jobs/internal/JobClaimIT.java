package app.cairn.jobs.internal;

import static app.cairn.jobs.internal.JobsTestConfiguration.START;
import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobType;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@JobsIntegrationTest
class JobClaimIT {

  private static final int JOB_COUNT = 40;

  @Autowired private JobQueue jobs;
  @Autowired private JobRepository repository;
  @Autowired private JobsProperties properties;
  @Autowired private MutableClock clock;
  @Autowired private JdbcClient jdbc;

  @BeforeEach
  void cleanQueue() {
    jdbc.sql("delete from jobs.job").update();
    clock.set(START);
  }

  @Test
  void twoWorkersPollingAtOnceNeverRunTheSameJobTwice() throws Exception {
    List<UUID> documents = IntStream.range(0, JOB_COUNT).mapToObj(i -> UUID.randomUUID()).toList();
    documents.forEach(doc -> jobs.enqueue(JobType.EXTRACT, doc));
    ScriptedJobHandler handler = new ScriptedJobHandler();
    JobWorker a = worker("worker-a", handler);
    JobWorker b = worker("worker-b", handler);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);

    Future<Integer> ranByA = pool.submit(drain(a, start));
    Future<Integer> ranByB = pool.submit(drain(b, start));
    start.countDown();
    int total = ranByA.get(60, TimeUnit.SECONDS) + ranByB.get(60, TimeUnit.SECONDS);
    pool.shutdown();

    assertThat(total).isEqualTo(JOB_COUNT);
    assertThat(documents).allSatisfy(doc -> assertThat(handler.calls(doc)).isEqualTo(1));
    assertThat(
            jdbc.sql("select count(*) from jobs.job where status = 'done' and attempts = 1")
                .query(Integer.class)
                .single())
        .isEqualTo(JOB_COUNT);
  }

  private JobWorker worker(String id, ScriptedJobHandler handler) {
    return new JobWorker(repository, List.of(handler), new RetryPolicy(), clock, properties, id);
  }

  // Polls until the queue is empty and returns how many jobs this worker ran.
  private static Callable<Integer> drain(JobWorker worker, CountDownLatch start) {
    return () -> {
      start.await();
      int ran = 0;
      while (worker.pollOnce()) {
        ran++;
      }
      return ran;
    };
  }
}
