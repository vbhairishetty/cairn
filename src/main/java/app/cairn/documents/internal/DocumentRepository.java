package app.cairn.documents.internal;

import app.cairn.documents.DocumentKind;
import app.cairn.documents.StoredDocument;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL for {@code documents.document}. Each statement runs on its own, outside a transaction. */
@Repository
class DocumentRepository {

  private static final String COLUMNS = "id, kind, sha256, bytes, page_count";

  private final JdbcClient jdbc;

  DocumentRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Inserts a document row.
   *
   * @throws org.springframework.dao.DuplicateKeyException when the SHA-256 is already stored
   */
  void insert(StoredDocument document, String storageName, Instant uploadedAt) {
    jdbc.sql(
            """
            insert into documents.document
              (id, kind, sha256, bytes, page_count, storage_name, uploaded_at)
            values (:id, :kind, :sha256, :bytes, :pageCount, :storageName, :uploadedAt)
            """)
        .param("id", document.id())
        .param("kind", document.kind().code())
        .param("sha256", document.sha256())
        .param("bytes", document.bytes())
        .param("pageCount", document.pageCount())
        .param("storageName", storageName)
        .param("uploadedAt", OffsetDateTime.ofInstant(uploadedAt, ZoneOffset.UTC))
        .update();
  }

  Optional<DocumentRow> findBySha256(String sha256) {
    return jdbc.sql(
            "select " + COLUMNS + ", storage_name from documents.document where sha256 = :sha256")
        .param("sha256", sha256)
        .query((rs, n) -> new DocumentRow(existing(rs), rs.getString("storage_name")))
        .optional();
  }

  /** Generated names of every stored file. */
  Set<String> storageNames() {
    return Set.copyOf(
        jdbc.sql("select storage_name from documents.document").query(String.class).list());
  }

  Optional<StoredDocument> findById(UUID id) {
    return jdbc.sql("select " + COLUMNS + " from documents.document where id = :id")
        .param("id", id)
        .query((rs, n) -> existing(rs))
        .optional();
  }

  /** The row with its generated storage name, for opening the file. */
  Optional<DocumentRow> findRowById(UUID id) {
    return jdbc.sql("select " + COLUMNS + ", storage_name from documents.document where id = :id")
        .param("id", id)
        .query((rs, n) -> new DocumentRow(existing(rs), rs.getString("storage_name")))
        .optional();
  }

  private static StoredDocument existing(ResultSet rs) throws SQLException {
    return new StoredDocument(
        rs.getObject("id", UUID.class),
        DocumentKind.fromCode(rs.getString("kind")).orElseThrow(),
        rs.getString("sha256"),
        rs.getLong("bytes"),
        rs.getInt("page_count"),
        false);
  }
}
