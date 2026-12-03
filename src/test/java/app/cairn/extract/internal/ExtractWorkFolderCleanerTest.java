package app.cairn.extract.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.util.unit.DataSize;

/** Criterion 12: leftover work files are deleted at startup, and nothing else. */
class ExtractWorkFolderCleanerTest {

  @TempDir Path dataDir;

  @Test
  void leftoverWorkFilesAreDeletedAndEverythingElseIsKept() throws IOException {
    Path work = Files.createDirectory(dataDir.resolve("extract"));
    Path leftover = Files.writeString(work.resolve("extract-" + UUID.randomUUID() + ".part"), "x");
    Path planted = Files.writeString(work.resolve("extract-notauuid.part"), "x");
    Path fontCache = Files.writeString(work.resolve(".pdfbox.cache"), "x");
    Path other = Files.writeString(work.resolve("notes.txt"), "x");
    Path folder = Files.createDirectory(work.resolve("extract-folder.part"));
    Path nested = Files.writeString(folder.resolve("extract-" + UUID.randomUUID() + ".part"), "x");
    Path outside = Files.writeString(dataDir.resolve("target.txt"), "keep");
    Path link = Files.createSymbolicLink(work.resolve("extract-link.part"), outside);

    int removed = cleaner(work).removeLeftovers();

    assertThat(removed).isEqualTo(1);
    assertThat(leftover).doesNotExist();
    assertThat(planted).exists();
    assertThat(fontCache).exists();
    assertThat(other).exists();
    assertThat(nested).exists();
    assertThat(Files.isSymbolicLink(link)).isTrue();
    assertThat(outside).hasContent("keep");
  }

  @Test
  void aMissingWorkFolderRemovesNothing() {
    assertThat(cleaner(dataDir.resolve("absent")).removeLeftovers()).isZero();
  }

  /** Spring runs these after every singleton exists and before any lifecycle bean starts. */
  @Test
  void itRunsBeforeTheJobWorkerStarts() throws IOException {
    Path work = Files.createDirectory(dataDir.resolve("extract"));
    Path leftover = Files.writeString(work.resolve("extract-" + UUID.randomUUID() + ".part"), "x");
    ExtractWorkFolderCleaner cleaner = cleaner(work);

    cleaner.afterSingletonsInstantiated();

    assertThat(cleaner).isInstanceOf(SmartInitializingSingleton.class);
    assertThat(leftover).doesNotExist();
  }

  private static ExtractWorkFolderCleaner cleaner(Path work) {
    return new ExtractWorkFolderCleaner(
        new ExtractProperties(
            work, DataSize.ofMegabytes(256), DataSize.ofMegabytes(4), Duration.ofSeconds(30)));
  }
}
