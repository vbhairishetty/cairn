package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.cairn.documents.RejectionReason;
import app.cairn.documents.SyntheticPdfs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PdfInspectorTest {

  private static final Duration LIMIT = Duration.ofSeconds(30);

  @TempDir Path dir;

  private final CountDownLatch release = new CountDownLatch(1);
  private PdfInspector inspector;

  @AfterEach
  void closeInspector() {
    release.countDown();
    if (inspector != null) {
      inspector.close();
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 50})
  void pdfWithinThePageLimitIsAcceptedWithItsPageCount(int pages) throws IOException {
    inspector = new PdfInspector(50, LIMIT, dir);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(pages)));

    assertThat(result).isEqualTo(new PdfInspection.Accepted(pages));
  }

  @Test
  void pdfWithOneMorePageThanTheLimitIsRefused() throws IOException {
    inspector = new PdfInspector(50, LIMIT, dir);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(51)));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.TOO_MANY_PAGES));
  }

  @Test
  void pdfThatNeedsAUserPasswordIsRefusedAsEncrypted() throws IOException {
    inspector = new PdfInspector(50, LIMIT, dir);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.encryptedWithUserPassword()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF));
  }

  @Test
  void pdfEncryptedWithOnlyAnOwnerPasswordIsRefusedAsEncrypted() throws IOException {
    inspector = new PdfInspector(50, LIMIT, dir);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.encryptedWithOwnerPasswordOnly()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.ENCRYPTED_PDF));
  }

  @Test
  void magicBytesFollowedByGarbageAreRefusedAsNotAPdf() throws IOException {
    inspector = new PdfInspector(50, LIMIT, dir);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.magicBytesThenGarbage()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.NOT_A_PDF));
  }

  @Test
  void pdfWithoutPagesIsRefusedAsNotAPdf() throws IOException {
    inspector = new PdfInspector(50, LIMIT, dir);

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withoutPages()));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.NOT_A_PDF));
  }

  @Test
  void counterThatRunsPastTheLimitIsRefusedAsParseTimeout() throws IOException {
    inspector =
        new PdfInspector(
            50,
            Duration.ofMillis(100),
            (file, maxPages) -> {
              release.await(1, TimeUnit.MINUTES);
              return new PdfInspection.Accepted(1);
            });

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(1)));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.PARSE_TIMEOUT));
  }

  @Test
  void counterIsInterruptedWhenItRunsPastTheLimit() throws Exception {
    CountDownLatch interrupted = new CountDownLatch(1);
    inspector =
        new PdfInspector(
            50,
            Duration.ofMillis(100),
            (file, maxPages) -> {
              try {
                release.await(1, TimeUnit.MINUTES);
              } catch (InterruptedException e) {
                interrupted.countDown();
              }
              return new PdfInspection.Accepted(1);
            });

    inspector.inspect(write(SyntheticPdfs.withPages(1)));

    assertThat(interrupted.await(10, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void counterIOExceptionIsRefusedAsNotAPdf() throws IOException {
    inspector =
        new PdfInspector(
            50,
            LIMIT,
            (file, maxPages) -> {
              throw new IOException("synthetic parse failure");
            });

    PdfInspection result = inspector.inspect(write(SyntheticPdfs.withPages(1)));

    assertThat(result).isEqualTo(new PdfInspection.Refused(RejectionReason.NOT_A_PDF));
  }

  @Test
  void parserScratchFilesAreRemovedAfterInspection() throws IOException {
    inspector = new PdfInspector(50, LIMIT, dir);
    Path file = write(SyntheticPdfs.withPages(3));

    inspector.inspect(file);

    try (var listing = Files.list(dir)) {
      assertThat(listing).containsExactly(file);
    }
  }

  private Path write(byte[] bytes) throws IOException {
    return Files.write(dir.resolve("input.bin"), bytes);
  }
}
