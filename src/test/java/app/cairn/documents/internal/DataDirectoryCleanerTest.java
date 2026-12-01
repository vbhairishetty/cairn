package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DataDirectoryCleanerTest {

  private static final String KNOWN = "11111111-1111-1111-1111-111111111111.pdf";
  private static final String ORPHAN = "22222222-2222-2222-2222-222222222222.pdf";

  @TempDir Path dir;

  @ParameterizedTest
  @ValueSource(
      strings = {
        "upload-33333333-3333-3333-3333-333333333333.part",
        "PDFBox1234567890.tmp",
        "multipart/upload_0f6f8a2e_7c1b_4d52_9a7e_3b8f0c4d2e1a_00000001.tmp"
      })
  void startupRemovesEachKindOfNeverCommittedLeftover(String leftover) throws IOException {
    LocalFileStore files = new LocalFileStore(dir);
    Path file = Files.createFile(dir.resolve(leftover));

    new DataDirectoryCleaner(files, new KnownNames(Set.of())).afterSingletonsInstantiated();

    assertThat(file).doesNotExist();
  }

  @Test
  void orphanPdfIsKeptAndCounted() throws IOException {
    LocalFileStore files = new LocalFileStore(dir);
    Files.createFile(dir.resolve(KNOWN));
    Files.createFile(dir.resolve(ORPHAN));
    DataDirectoryCleaner cleaner = new DataDirectoryCleaner(files, new KnownNames(Set.of(KNOWN)));

    cleaner.afterSingletonsInstantiated();

    assertThat(dir.resolve(KNOWN)).exists();
    assertThat(dir.resolve(ORPHAN)).exists();
    assertThat(cleaner.lastResult()).isEqualTo(new LocalFileStore.Leftovers(0, 1));
  }

  @Test
  void startupWithAnEmptyDocumentTableKeepsStoredPdfs() throws IOException {
    LocalFileStore files = new LocalFileStore(dir);
    Files.createFile(dir.resolve(KNOWN));
    Files.createFile(dir.resolve(ORPHAN));

    new DataDirectoryCleaner(files, new KnownNames(Set.of())).afterSingletonsInstantiated();

    assertThat(dir.resolve(KNOWN)).exists();
    assertThat(dir.resolve(ORPHAN)).exists();
  }

  /** Answers the stored names only; the cleaner uses nothing else. */
  private static final class KnownNames extends DocumentRepository {
    private final Set<String> names;

    KnownNames(Set<String> names) {
      super(null);
      this.names = names;
    }

    @Override
    Set<String> storageNames() {
      return names;
    }
  }
}
