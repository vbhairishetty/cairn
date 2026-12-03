package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.DocumentsTestConfiguration;
import app.cairn.documents.StoreResult;
import app.cairn.jobs.JobQueue;
import app.cairn.jobs.JobStatus;
import app.cairn.jobs.JobType;
import app.cairn.jobs.internal.JobWorker;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Criteria 10 and 14: the real application, with its one extractor, runs an extraction job on the
 * public Kaiser SBC through the child process. Cell text is checked by containment and never
 * printed. Without the fixture the test skips locally and fails in CI.
 */
@SpringBootTest(classes = CairnApplication.class, properties = "cairn.jobs.worker-enabled=false")
@Import({TestcontainersConfiguration.class, DocumentsTestConfiguration.class})
class ExtractKaiserIT {

  private static final Path KAISER =
      Path.of("src/test/resources/fixtures/sbc/pdf/kaiser-seattle-most-standard-2026.pdf");

  @Autowired private ApplicationContext context;
  @Autowired private DocumentStore store;
  @Autowired private JobQueue jobs;
  @Autowired private JobWorker worker;
  @Autowired private JdbcClient jdbc;

  // Skips only outside CI; in CI a missing fixture passes the assumption and fails the assertion.
  @BeforeEach
  void requireTheFixture() {
    assumeThat(Files.isRegularFile(KAISER) || System.getenv("CI") != null)
        .as("run scripts/fixtures/fetch-sbc-fixtures.sh to fetch the Kaiser fixture")
        .isTrue();
    assertThat(KAISER).as("the Kaiser fixture must be fetched in CI").isRegularFile();
  }

  @Test
  void theIsolatedExtractorIsTheOnlyCellExtractor() {
    assertThat(context.getBeansOfType(CellExtractor.class).values())
        .singleElement()
        .isInstanceOf(IsolatedTextExtractor.class);
  }

  @Test
  void anExtractionJobOnTheKaiserSbcIsDoneWithRowsOnEveryPage() throws IOException {
    UUID documentId = storeKaiser();
    UUID jobId = jobs.enqueue(JobType.EXTRACT, documentId);

    worker.pollOnce();

    assertThat(jobs.status(jobId).orElseThrow().status()).isEqualTo(JobStatus.DONE);
    assertThat(pages(documentId)).containsExactly(1, 2, 3, 4, 5, 6);
    assertThat(
            jdbc.sql(
                    "select count(*) from extract.raw_cell where document_id = :id and page = 2"
                        + " and position('Emergency room care' in raw_text) > 0")
                .param("id", documentId)
                .query(Integer.class)
                .single())
        .isPositive();
  }

  @Test
  void theChildsOutputForTheKaiserSbcIsUnder1MegabyteAnd5000Lines() {
    TextExtractorMain.Result result = TextExtractorMain.run(KAISER.toAbsolutePath(), 50);

    long bytes =
        result.lines().stream().mapToLong(l -> l.getBytes(StandardCharsets.UTF_8).length + 1).sum();
    assertThat(result.exitCode()).isZero();
    assertThat(result.lines()).hasSizeLessThan(5_000);
    assertThat(bytes).isLessThan(1024L * 1024);
  }

  private UUID storeKaiser() throws IOException {
    try (InputStream in = Files.newInputStream(KAISER)) {
      StoreResult result = store.store(DocumentKind.SBC, in);
      return ((StoreResult.Stored) result).document().id();
    }
  }

  private List<Integer> pages(UUID documentId) {
    return jdbc.sql(
            "select distinct page from extract.raw_cell where document_id = :id order by page")
        .param("id", documentId)
        .query(Integer.class)
        .list();
  }
}
