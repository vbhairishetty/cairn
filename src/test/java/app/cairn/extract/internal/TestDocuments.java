package app.cairn.extract.internal;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.DocumentStore;
import app.cairn.documents.StoreResult;
import app.cairn.documents.SyntheticPdfs;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** Stores a new synthetic one-page PDF; a comment after the end makes each one unique. */
final class TestDocuments {

  private TestDocuments() {}

  static byte[] uniquePdf() {
    byte[] pdf = SyntheticPdfs.withPages(1);
    byte[] tail = ("\n%" + UUID.randomUUID() + "\n").getBytes(StandardCharsets.US_ASCII);
    byte[] unique = Arrays.copyOf(pdf, pdf.length + tail.length);
    System.arraycopy(tail, 0, unique, pdf.length, tail.length);
    return unique;
  }

  static UUID store(DocumentStore store, byte[] pdf) {
    StoreResult result = store.store(DocumentKind.SBC, new ByteArrayInputStream(pdf));
    return ((StoreResult.Stored) result).document().id();
  }

  static UUID store(DocumentStore store) {
    return store(store, uniquePdf());
  }
}
