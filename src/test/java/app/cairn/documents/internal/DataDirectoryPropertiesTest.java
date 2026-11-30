package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.unit.DataSize;

class DataDirectoryPropertiesTest {

  @TempDir Path dir;

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(DocumentsConfiguration.class);

  @Test
  void existingWritableDirectoryStartsWithTheDesignLimitsByDefault() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir)
        .run(context -> {
          assertThat(context).hasNotFailed();
          DocumentsProperties properties = context.getBean(DocumentsProperties.class);
          assertThat(properties.dataDir()).isEqualTo(dir);
          assertThat(properties.maxBytes()).isEqualTo(DataSize.ofMegabytes(10));
          assertThat(properties.maxPages()).isEqualTo(50);
          assertThat(properties.parseTimeout()).isEqualTo(Duration.ofSeconds(30));
        });
  }

  @Test
  void missingDataDirectorySettingFailsStartup() {
    runner.run(context -> assertThat(context).hasFailed());
  }

  @Test
  void dataDirectoryThatDoesNotExistFailsStartup() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir.resolve("absent"))
        .run(context ->
            assertThat(context)
                .getFailure()
                .rootCause()
                .hasMessageContaining("cairn.documents.data-dir"));
  }

  @Test
  void dataDirectoryThatIsAFileFailsStartup() throws IOException {
    Path file = Files.createFile(dir.resolve("plain-file"));

    runner
        .withPropertyValues("cairn.documents.data-dir=" + file)
        .run(context ->
            assertThat(context)
                .getFailure()
                .rootCause()
                .hasMessageContaining("cairn.documents.data-dir"));
  }

  @Test
  void readOnlyDataDirectoryFailsStartup() throws IOException {
    Path readOnly = Files.createDirectory(dir.resolve("read-only"));
    Files.setPosixFilePermissions(readOnly, PosixFilePermissions.fromString("r-x------"));

    runner
        .withPropertyValues("cairn.documents.data-dir=" + readOnly)
        .run(context ->
            assertThat(context)
                .getFailure()
                .rootCause()
                .hasMessageContaining("cairn.documents.data-dir"));
  }

  @Test
  void startupFailureDoesNotNameTheDirectory() {
    Path absent = dir.resolve("absent-directory-name");

    runner
        .withPropertyValues("cairn.documents.data-dir=" + absent)
        .run(context ->
            assertThat(context)
                .getFailure()
                .rootCause()
                .message()
                .doesNotContain("absent-directory-name"));
  }

  @Test
  void zeroPageLimitFailsStartup() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir, "cairn.documents.max-pages=0")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void zeroByteLimitFailsStartup() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir, "cairn.documents.max-bytes=0B")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void zeroParseTimeoutFailsStartup() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir, "cairn.documents.parse-timeout=0s")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void negativeParseSlotWaitFailsStartup() {
    runner
        .withPropertyValues(
            "cairn.documents.data-dir=" + dir, "cairn.documents.parse-slot-wait=-1s")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void zeroParseSlotWaitMeansRefuseAtOnceAndIsAccepted() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir, "cairn.documents.parse-slot-wait=0s")
        .run(context ->
            assertThat(context.getBean(DocumentsProperties.class).parseSlotWait())
                .isEqualTo(Duration.ZERO));
  }

  @Test
  void zeroLiveParsesFailsStartup() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir, "cairn.documents.max-live-parses=0")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void startupCreatesAnOwnerOnlyMultipartDirectoryInsideTheDataDirectory() {
    runner
        .withPropertyValues("cairn.documents.data-dir=" + dir)
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(dir.resolve("multipart")).isDirectory();
          assertThat(Files.getPosixFilePermissions(dir.resolve("multipart")))
              .isEqualTo(PosixFilePermissions.fromString("rwx------"));
        });
  }
}
