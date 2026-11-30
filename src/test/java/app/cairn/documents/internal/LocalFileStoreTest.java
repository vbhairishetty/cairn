package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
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
  void startupProbeLeavesOnlyTheMultipartDirectoryBehind() throws IOException {
    new LocalFileStore(dir);

    try (Stream<Path> listing = Files.list(dir)) {
      assertThat(listing).containsExactly(dir.resolve("multipart"));
    }
  }

  @Test
  void leftoversFromAKilledProcessAreRemovedAndEverythingElseIsKept() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    String known = "11111111-1111-1111-1111-111111111111.pdf";
    Files.createFile(dir.resolve(known));
    Files.createFile(dir.resolve("22222222-2222-2222-2222-222222222222.pdf"));
    Files.createFile(dir.resolve("upload-33333333-3333-3333-3333-333333333333.part"));
    Files.createFile(dir.resolve("PDFBox1234567890.tmp"));
    Files.createFile(dir.resolve("multipart").resolve("upload_abc_00000001.tmp"));
    Files.createFile(dir.resolve("notes.txt"));
    Files.createFile(dir.resolve("Report.pdf"));
    Files.createDirectory(dir.resolve("keep-dir"));

    store.removeLeftovers(Set.of(known));

    try (Stream<Path> listing = Files.list(dir)) {
      assertThat(listing.map(p -> p.getFileName().toString()))
          .containsExactlyInAnyOrder(known, "notes.txt", "Report.pdf", "keep-dir", "multipart");
    }
    try (Stream<Path> listing = Files.list(dir.resolve("multipart"))) {
      assertThat(listing).isEmpty();
    }
  }

  @Test
  void multipartDirectoryIsInsideTheDataDirectory() {
    LocalFileStore store = new LocalFileStore(dir);

    assertThat(store.multipartDirectory()).isEqualTo(dir.toAbsolutePath().resolve("multipart"));
  }
}
