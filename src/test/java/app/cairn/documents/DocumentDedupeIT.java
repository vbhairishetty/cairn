package app.cairn.documents;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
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
class DocumentDedupeIT {

  private static final int UPLOADERS = 8;

  @Autowired private DocumentStore store;
  @Autowired private UploadTestData data;

  @BeforeEach
  void startEmpty() {
    data.reset();
  }

  @Test
  void sameFileTwiceIsOneDocument() {
    byte[] pdf = SyntheticPdfs.withPages(2);
    StoredDocument first = stored(store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf)));

    StoredDocument second = stored(store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf)));

    assertThat(first.created()).isTrue();
    assertThat(second.created()).isFalse();
    assertThat(second.id()).isEqualTo(first.id());
    assertThat(data.documentCount()).isEqualTo(1);
    assertThat(data.files()).hasSize(1);
  }

  @Test
  void sameFileWithAnotherKindIsAConflictAndKeepsTheFirstKind() {
    byte[] pdf = SyntheticPdfs.withPages(2);
    StoredDocument first = stored(store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf)));

    StoreResult second = store.store(DocumentKind.VISION, new ByteArrayInputStream(pdf));

    assertThat(second).isEqualTo(new StoreResult.KindConflict(first.id()));
    assertThat(store.find(first.id()))
        .get()
        .extracting(StoredDocument::kind)
        .isEqualTo(DocumentKind.SBC);
    assertThat(data.files()).hasSize(1);
  }

  @Test
  void concurrentUploadsOfTheSameFileEndWithOneDocumentAndOneFile() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(5);
    CyclicBarrier start = new CyclicBarrier(UPLOADERS);
    Callable<StoredDocument> upload =
        () -> {
          start.await(30, TimeUnit.SECONDS);
          return stored(store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf)));
        };
    List<StoredDocument> results;
    try (ExecutorService pool = Executors.newFixedThreadPool(UPLOADERS)) {
      List<Future<StoredDocument>> futures =
          pool.invokeAll(IntStream.range(0, UPLOADERS).mapToObj(i -> upload).toList());
      results = futures.stream().map(DocumentDedupeIT::join).toList();
    }

    assertThat(results).filteredOn(StoredDocument::created).hasSize(1);
    assertThat(results).extracting(StoredDocument::id).containsOnly(results.get(0).id());
    assertThat(data.documentCount()).isEqualTo(1);
    assertThat(data.files())
        .extracting(Object::toString)
        .containsExactlyElementsOf(data.storageNames());
  }

  private static StoredDocument stored(StoreResult result) {
    assertThat(result).isInstanceOf(StoreResult.Stored.class);
    return ((StoreResult.Stored) result).document();
  }

  private static StoredDocument join(Future<StoredDocument> future) {
    try {
      return future.get(60, TimeUnit.SECONDS);
    } catch (Exception e) {
      throw new AssertionError("upload failed", e);
    }
  }
}
