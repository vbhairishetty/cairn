package app.cairn.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

// Eight uploads parse at once in the concurrency tests, above the default cap of 2 live parses.
@SpringBootTest(
    classes = CairnApplication.class,
    properties = {"cairn.jobs.worker-enabled=false", "cairn.documents.max-live-parses=8"})
@Import({TestcontainersConfiguration.class, DocumentsTestConfiguration.class})
class DocumentStoreIT {

  private static final int TEN_MB = 10 * 1024 * 1024;
  private static final String GENERATED_PDF =
      "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.pdf";

  @Autowired private DocumentStore store;
  @Autowired private UploadTestData data;
  @Autowired private JdbcClient jdbc;

  @BeforeEach
  void startEmpty() {
    data.reset();
  }

  @Test
  void validPdfIsStoredWithItsHashSizeAndPageCount() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(3);

    StoreResult result = store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf));

    assertThat(result).isInstanceOf(StoreResult.Stored.class);
    StoredDocument document = ((StoreResult.Stored) result).document();
    assertThat(document.created()).isTrue();
    assertThat(document.kind()).isEqualTo(DocumentKind.SBC);
    assertThat(document.sha256()).isEqualTo(sha256(pdf));
    assertThat(document.bytes()).isEqualTo(pdf.length);
    assertThat(document.pageCount()).isEqualTo(3);
    assertThat(store.find(document.id())).contains(withCreated(document, false));
  }

  @Test
  void storedFileHasAGeneratedNameAndTheUploadedBytes() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(1);

    store.store(DocumentKind.DENTAL, new ByteArrayInputStream(pdf));

    assertThat(data.storageNames()).singleElement().asString().matches(GENERATED_PDF);
    assertThat(data.files())
        .extracting(Object::toString)
        .containsExactlyElementsOf(data.storageNames());
    assertThat(Files.readAllBytes(data.dataDir().resolve(data.storageNames().get(0))))
        .isEqualTo(pdf);
  }

  @Test
  void duplicateWhoseStoredFileIsMissingRestoresIt() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(2);
    StoreResult first = store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf));
    String storageName = data.storageNames().get(0);
    Files.delete(data.dataDir().resolve(storageName));

    StoreResult second = store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf));

    assertThat(((StoreResult.Stored) second).document().id())
        .isEqualTo(((StoreResult.Stored) first).document().id());
    assertThat(data.dataDir().resolve(storageName)).exists();
    assertThat(Files.readAllBytes(data.dataDir().resolve(storageName))).isEqualTo(pdf);
    assertThat(data.files()).extracting(Object::toString).containsExactly(storageName);
  }

  @Test
  void openReturnsTheStoredBytes() throws Exception {
    byte[] pdf = SyntheticPdfs.withPages(2);
    UUID id = idOf(store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf)));

    byte[] read;
    try (InputStream in = store.open(id).orElseThrow()) {
      read = in.readAllBytes();
    }

    assertThat(read).isEqualTo(pdf);
  }

  @Test
  void openUnknownIdIsEmpty() {
    assertThat(store.open(UUID.randomUUID())).isEmpty();
  }

  @Test
  void openMissingFileThrowsWithoutAPath() throws Exception {
    UUID id =
        idOf(store.store(DocumentKind.SBC, new ByteArrayInputStream(SyntheticPdfs.withPages(1))));
    String storageName = data.storageNames().get(0);
    Files.delete(data.dataDir().resolve(storageName));

    assertThatThrownBy(() -> store.open(id))
        .isInstanceOf(DocumentStorageException.class)
        .hasNoCause()
        .hasMessageNotContaining(storageName)
        .hasMessageNotContaining(data.dataDir().toString())
        .hasMessageNotContaining(id.toString());
  }

  @Test
  void openOfAStorageNameThatIsNotGeneratedThrowsWithoutAPath() throws Exception {
    UUID id =
        idOf(store.store(DocumentKind.SBC, new ByteArrayInputStream(SyntheticPdfs.withPages(1))));
    String storageName = data.storageNames().get(0);
    Files.writeString(data.dataDir().resolve("planted.pdf"), "%PDF-planted");
    jdbc.sql("update documents.document set storage_name = 'planted.pdf' where id = :id")
        .param("id", id)
        .update();

    assertThatThrownBy(() -> store.open(id))
        .isInstanceOf(DocumentStorageException.class)
        .hasNoCause()
        .hasMessageNotContaining("planted")
        .hasMessageNotContaining(storageName)
        .hasMessageNotContaining(data.dataDir().toString());
  }

  @Test
  void unknownIdIsNotFound() {
    assertThat(store.find(UUID.randomUUID())).isEmpty();
  }

  static Stream<Arguments> refusedUploads() {
    return Stream.of(
        Arguments.argumentSet("empty file", new byte[0], RejectionReason.NOT_A_PDF),
        Arguments.argumentSet(
            "html", SyntheticPdfs.htmlPretendingToBePdf(), RejectionReason.NOT_A_PDF),
        Arguments.argumentSet(
            "garbage after magic bytes",
            SyntheticPdfs.magicBytesThenGarbage(),
            RejectionReason.NOT_A_PDF),
        Arguments.argumentSet("no pages", SyntheticPdfs.withoutPages(), RejectionReason.NOT_A_PDF),
        Arguments.argumentSet(
            "51 pages", SyntheticPdfs.withPages(51), RejectionReason.TOO_MANY_PAGES),
        Arguments.argumentSet(
            "user password",
            SyntheticPdfs.encryptedWithUserPassword(),
            RejectionReason.ENCRYPTED_PDF),
        Arguments.argumentSet(
            "owner password only",
            SyntheticPdfs.encryptedWithOwnerPasswordOnly(),
            RejectionReason.ENCRYPTED_PDF));
  }

  @ParameterizedTest
  @MethodSource("refusedUploads")
  void refusedUploadLeavesNoRowAndNoFile(byte[] bytes, RejectionReason reason) {
    StoreResult result = store.store(DocumentKind.SBC, new ByteArrayInputStream(bytes));

    assertThat(result).isEqualTo(new StoreResult.Rejected(reason));
    assertThat(data.documentCount()).isZero();
    assertThat(data.files()).isEmpty();
  }

  @Test
  void oversizedUploadIsRefusedWithoutReadingMuchPastTheLimit() {
    CountingStream body = new CountingStream(pdfPrefixed(3L * TEN_MB));

    StoreResult result = store.store(DocumentKind.SBC, body);

    assertThat(result).isEqualTo(new StoreResult.Rejected(RejectionReason.FILE_TOO_LARGE));
    assertThat(body.read).isBetween(TEN_MB + 1L, TEN_MB + 128L * 1024);
    assertThat(data.documentCount()).isZero();
    assertThat(data.files()).isEmpty();
  }

  @Test
  void uploadOfExactlyTheLimitIsNotRefusedForSize() {
    StoreResult result = store.store(DocumentKind.SBC, pdfPrefixed(TEN_MB));

    assertThat(result).isEqualTo(new StoreResult.Rejected(RejectionReason.NOT_A_PDF));
  }

  @Test
  void nonPdfIsRefusedAfterReadingOnlyTheMagicBytes() {
    CountingStream body = new CountingStream(new ByteArrayInputStream(new byte[TEN_MB]));

    StoreResult result = store.store(DocumentKind.SBC, body);

    assertThat(result).isEqualTo(new StoreResult.Rejected(RejectionReason.NOT_A_PDF));
    assertThat(body.read).isEqualTo(5);
  }

  @Test
  void streamFailureMidUploadLeavesNoTemporaryFile() {
    InputStream failing =
        new SequenceInputStream(
            new ByteArrayInputStream("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)),
            new InputStream() {
              @Override
              public int read() throws IOException {
                throw new IOException("synthetic client disconnect");
              }

              @Override
              public int read(byte[] buffer, int offset, int length) throws IOException {
                throw new IOException("synthetic client disconnect");
              }
            });

    assertThatThrownBy(() -> store.store(DocumentKind.SBC, failing))
        .isInstanceOf(DocumentStorageException.class)
        .hasMessageNotContaining("synthetic client disconnect")
        .hasNoCause();
    assertThat(data.files()).isEmpty();
    assertThat(data.documentCount()).isZero();
  }

  private static InputStream pdfPrefixed(long totalBytes) {
    byte[] magic = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    return new SequenceInputStream(
        new ByteArrayInputStream(magic), new ZeroStream(totalBytes - magic.length));
  }

  private static UUID idOf(StoreResult result) {
    return ((StoreResult.Stored) result).document().id();
  }

  private static StoredDocument withCreated(StoredDocument document, boolean created) {
    return new StoredDocument(
        document.id(),
        document.kind(),
        document.sha256(),
        document.bytes(),
        document.pageCount(),
        created);
  }

  private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  /** Spaces, produced lazily, so a huge body costs no memory. */
  private static final class ZeroStream extends InputStream {
    private long remaining;

    ZeroStream(long bytes) {
      this.remaining = bytes;
    }

    @Override
    public int read() {
      if (remaining <= 0) {
        return -1;
      }
      remaining--;
      return ' ';
    }

    @Override
    public int read(byte[] buffer, int offset, int length) {
      if (remaining <= 0) {
        return -1;
      }
      int count = (int) Math.min(length, remaining);
      java.util.Arrays.fill(buffer, offset, offset + count, (byte) ' ');
      remaining -= count;
      return count;
    }
  }

  /** Counts the bytes the store pulled from the client. */
  private static final class CountingStream extends InputStream {
    private final InputStream in;
    private long read;

    CountingStream(InputStream in) {
      this.in = in;
    }

    @Override
    public int read() throws IOException {
      int b = in.read();
      if (b >= 0) {
        read++;
      }
      return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int count = in.read(buffer, offset, length);
      if (count > 0) {
        read += count;
      }
      return count;
    }
  }
}
