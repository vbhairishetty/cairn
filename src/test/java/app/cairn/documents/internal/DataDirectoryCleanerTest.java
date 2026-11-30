package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataDirectoryCleanerTest {

  private static final String KNOWN = "11111111-1111-1111-1111-111111111111.pdf";
  private static final String ORPHAN = "22222222-2222-2222-2222-222222222222.pdf";

  @TempDir Path dir;

  @Test
  void startupKeepsFilesWithADocumentRowAndRemovesOrphans() throws IOException {
    LocalFileStore files = new LocalFileStore(dir);
    Files.createFile(dir.resolve(KNOWN));
    Files.createFile(dir.resolve(ORPHAN));
    Files.createFile(dir.resolve("upload-33333333-3333-3333-3333-333333333333.part"));

    new DataDirectoryCleaner(files, new KnownNames(Set.of(KNOWN))).afterSingletonsInstantiated();

    assertThat(dir.resolve(KNOWN)).exists();
    assertThat(dir.resolve(ORPHAN)).doesNotExist();
    assertThat(dir.resolve("upload-33333333-3333-3333-3333-333333333333.part")).doesNotExist();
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
