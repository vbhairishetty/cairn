package app.cairn.web.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentsTestConfiguration;
import app.cairn.documents.StoreResult;
import app.cairn.documents.SyntheticPdfs;
import app.cairn.documents.UploadTestData;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

// Eight uploads parse at once in the concurrency tests, above the default cap of 2 live parses.
@SpringBootTest(
    classes = CairnApplication.class,
    properties = {"cairn.jobs.worker-enabled=false", "cairn.documents.max-live-parses=8"})
@Import({TestcontainersConfiguration.class, DocumentsTestConfiguration.class})
class UploadDedupeIT {

  private static final int UPLOADERS = 8;

  @Autowired private DocumentUploads uploads;
  @Autowired private UploadTestData data;

  @BeforeEach
  void startEmpty() {
    data.reset();
  }

  @Test
  void eightConcurrentUploadsOfTheSameFileQueueOneJob() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(5);
    CyclicBarrier start = new CyclicBarrier(UPLOADERS);
    Callable<DocumentUploads.Outcome> upload =
        () -> {
          start.await(30, TimeUnit.SECONDS);
          return uploads.upload(DocumentKind.SBC, new ByteArrayInputStream(pdf));
        };
    List<DocumentUploads.Outcome> outcomes;
    try (ExecutorService pool = Executors.newFixedThreadPool(UPLOADERS)) {
      List<Future<DocumentUploads.Outcome>> futures =
          pool.invokeAll(IntStream.range(0, UPLOADERS).mapToObj(i -> upload).toList());
      outcomes = futures.stream().map(UploadDedupeIT::join).toList();
    }

    assertThat(outcomes)
        .extracting(o -> ((StoreResult.Stored) o.result()).document().created())
        .containsOnlyOnce(true);
    assertThat(outcomes)
        .extracting(DocumentUploads.Outcome::jobId)
        .containsOnly(outcomes.get(0).jobId());
    assertThat(data.documentCount()).isEqualTo(1);
    assertThat(data.jobCount()).isEqualTo(1);
  }

  private static DocumentUploads.Outcome join(Future<DocumentUploads.Outcome> future) {
    try {
      return future.get(60, TimeUnit.SECONDS);
    } catch (Exception e) {
      throw new AssertionError("upload failed", e);
    }
  }
}
