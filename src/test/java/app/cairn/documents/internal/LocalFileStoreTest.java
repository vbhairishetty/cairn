package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalFileStoreTest {

  private static final String GENERATED_PDF =
      "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.pdf";

  @TempDir Path dir;

  @Test
  void tempFileIsCreatedInTheDataDirectoryReadableByTheOwnerOnly() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);

    Path temp = store.createTemp();

    assertThat(temp.getParent()).isEqualTo(dir);
    assertThat(Files.getPosixFilePermissions(temp))
        .isEqualTo(PosixFilePermissions.fromString("rw-------"));
  }

  @Test
  void commitMovesTheTempFileToAGeneratedPdfName() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    Path temp = store.createTemp();
    Files.write(temp, new byte[] {1, 2, 3});

    String name = store.commit(temp);

    assertThat(name).matches(GENERATED_PDF);
    assertThat(temp).doesNotExist();
    assertThat(dir.resolve(name)).hasBinaryContent(new byte[] {1, 2, 3});
  }

  @Test
  void eachCommitGetsADifferentName() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);

    String first = store.commit(store.createTemp());
    String second = store.commit(store.createTemp());

    assertThat(first).isNotEqualTo(second);
  }

  @Test
  void discardTempDeletesTheFile() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    Path temp = store.createTemp();

    store.discardTemp(temp);

    assertThat(temp).doesNotExist();
  }

  @Test
  void discardStoredDeletesTheFile() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    String name = store.commit(store.createTemp());

    store.discardStored(name);

    assertThat(dir.resolve(name)).doesNotExist();
  }

  @Test
  void discardStoredIgnoresANameItDidNotGenerate() throws IOException {
    Path outside = Files.createFile(dir.resolve("keep.txt"));
    LocalFileStore store = new LocalFileStore(Files.createDirectory(dir.resolve("data")));

    store.discardStored("../keep.txt");

    assertThat(outside).exists();
  }

  @Test
  void discardTempIgnoresAPathOutsideTheDataDirectory() throws IOException {
    Path outside = Files.createFile(dir.resolve("keep.part"));
    LocalFileStore store = new LocalFileStore(Files.createDirectory(dir.resolve("data")));

    store.discardTemp(outside);

    assertThat(outside).exists();
  }

  @Test
  void startupProbeLeavesNoFileBehind() throws IOException {
    new LocalFileStore(dir);

    try (Stream<Path> listing = Files.list(dir)) {
      assertThat(listing).isEmpty();
    }
  }
}
