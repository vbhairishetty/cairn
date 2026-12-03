package app.cairn.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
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

  private static final String ORPHAN = "22222222-2222-2222-2222-222222222222.pdf";
  private static final String TOMCAT_PART =
      "upload_0f6f8a2e_7c1b_4d52_9a7e_3b8f0c4d2e1a_00000001.tmp";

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
  void openReadsTheStoredFile() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    Path temp = store.createTemp();
    Files.write(temp, new byte[] {4, 5, 6});
    String name = store.commit(temp);

    byte[] read;
    try (InputStream in = store.open(name)) {
      read = in.readAllBytes();
    }

    assertThat(read).containsExactly(4, 5, 6);
  }

  @Test
  void openOfANameThatIsNotGeneratedFailsWithoutNamingIt() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    Files.writeString(dir.resolve("planted.pdf"), "%PDF-planted");

    assertThatThrownBy(() -> store.open("../planted.pdf"))
        .isInstanceOf(IOException.class)
        .hasMessageNotContaining("planted");
    assertThatThrownBy(() -> store.open("planted.pdf"))
        .isInstanceOf(IOException.class)
        .hasMessageNotContaining("planted");
  }

  @Test
  void openDoesNotFollowALinkAtAGeneratedName() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    Path outside = Files.writeString(dir.resolve("outside.txt"), "not a stored file");
    Files.createSymbolicLink(dir.resolve(ORPHAN), outside);

    assertThatThrownBy(() -> store.open(ORPHAN)).isInstanceOf(IOException.class);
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
  void neverCommittedLeftoversAreRemovedAndEverythingElseIsKept() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    Files.createFile(dir.resolve(ORPHAN));
    Files.createFile(dir.resolve("upload-33333333-3333-3333-3333-333333333333.part"));
    Files.createFile(dir.resolve("PDFBox1234567890.tmp"));
    Files.createFile(dir.resolve("multipart").resolve(TOMCAT_PART));
    Files.createFile(dir.resolve("multipart").resolve("notes.txt"));
    Files.createFile(dir.resolve("notes.txt"));
    Files.createFile(dir.resolve("Report.pdf"));
    Files.createDirectory(dir.resolve("keep-dir"));

    LocalFileStore.Leftovers leftovers = store.removeLeftovers(Set.of());

    assertThat(leftovers).isEqualTo(new LocalFileStore.Leftovers(3, 1));
    try (Stream<Path> listing = Files.list(dir)) {
      assertThat(listing.map(p -> p.getFileName().toString()))
          .containsExactlyInAnyOrder(ORPHAN, "notes.txt", "Report.pdf", "keep-dir", "multipart");
    }
    try (Stream<Path> listing = Files.list(dir.resolve("multipart"))) {
      assertThat(listing.map(p -> p.getFileName().toString())).containsExactly("notes.txt");
    }
  }

  @Test
  void storedPdfsWithARowAreNotCountedAsOrphans() throws IOException {
    LocalFileStore store = new LocalFileStore(dir);
    Files.createFile(dir.resolve(ORPHAN));

    LocalFileStore.Leftovers leftovers = store.removeLeftovers(Set.of(ORPHAN));

    assertThat(leftovers).isEqualTo(new LocalFileStore.Leftovers(0, 0));
    assertThat(dir.resolve(ORPHAN)).exists();
  }

  @Test
  void leftoverNamedLikeAPartButSymlinkedIsRemovedWithoutTouchingItsTarget() throws IOException {
    LocalFileStore store = new LocalFileStore(Files.createDirectory(dir.resolve("data")));
    Path target = Files.createFile(dir.resolve("target.txt"));
    Files.createSymbolicLink(dir.resolve("data").resolve("multipart").resolve(TOMCAT_PART), target);

    store.removeLeftovers(Set.of());

    assertThat(target).exists();
  }

  @Test
  void multipartDirectoryIsInsideTheDataDirectory() {
    LocalFileStore store = new LocalFileStore(dir);

    assertThat(store.multipartDirectory()).isEqualTo(dir.toAbsolutePath().resolve("multipart"));
  }
}
