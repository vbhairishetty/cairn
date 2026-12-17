package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import app.cairn.extract.RawCell;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL for {@code extract.raw_cell} and the advisory locks that order writers and delete-everything.
 * Every method runs in the caller's transaction.
 */
@Repository
class RawCellRepository {

  /**
   * First key of the writers' advisory lock {@code (WRITERS_LOCK_NAMESPACE, 0)}: held shared by
   * each writer and exclusively by {@code deleteAll}.
   */
  static final int WRITERS_LOCK_NAMESPACE = 0x45585452;

  /**
   * First key of the per-document lock {@code (DOCUMENT_LOCK_NAMESPACE,
   * hashtext(document_id::text))}, held by the one writer of a document. A separate namespace, so
   * no document key can equal the writers' key.
   */
  static final int DOCUMENT_LOCK_NAMESPACE = 0x45585444;

  private static final int BATCH_SIZE = 500;

  private final JdbcTemplate jdbcTemplate;
  private final JdbcClient jdbc;

  RawCellRepository(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
    this.jdbc = JdbcClient.create(jdbcTemplate);
  }

  /** A lock wait longer than this fails the transaction instead of hanging it. */
  void limitLockWait(Duration wait) {
    jdbc.sql("select set_config('lock_timeout', :wait, true)")
        .param("wait", wait.toMillis() + "ms")
        .query()
        .listOfRows();
  }

  void lockWritersShared() {
    jdbc.sql("select pg_advisory_xact_lock_shared(:namespace, 0)")
        .param("namespace", WRITERS_LOCK_NAMESPACE)
        .query()
        .listOfRows();
  }

  void lockWritersExclusive() {
    jdbc.sql("select pg_advisory_xact_lock(:namespace, 0)")
        .param("namespace", WRITERS_LOCK_NAMESPACE)
        .query()
        .listOfRows();
  }

  void lockDocument(UUID documentId) {
    jdbc.sql("select pg_advisory_xact_lock(:namespace, hashtext(cast(:documentId as text)))")
        .param("namespace", DOCUMENT_LOCK_NAMESPACE)
        .param("documentId", documentId)
        .query()
        .listOfRows();
  }

  void deleteByDocument(UUID documentId) {
    jdbc.sql("delete from extract.raw_cell where document_id = :documentId")
        .param("documentId", documentId)
        .update();
  }

  /** The document's cells by page, section order (as {@link CellSection}), row and column. */
  List<RawCell> findByDocument(UUID documentId) {
    return jdbc.sql(
            """
            select id, page, section, row_idx, col_idx, raw_text
            from extract.raw_cell
            where document_id = :documentId
            order by page,
              case section
                when 'header' then 0
                when 'important_questions' then 1
                when 'services' then 2
                when 'excluded_services' then 3
                when 'coverage_examples' then 4
                else 5
              end,
              row_idx, col_idx
            """)
        .param("documentId", documentId)
        .query((rs, n) ->
            new RawCell(
                rs.getObject("id", UUID.class),
                rs.getInt("page"),
                CellSection.valueOf(rs.getString("section").toUpperCase(Locale.ROOT)),
                rs.getInt("row_idx"),
                rs.getInt("col_idx"),
                rs.getString("raw_text")))
        .list();
  }

  void deleteAll() {
    jdbc.sql("delete from extract.raw_cell").update();
  }

  /** Inserts the cells with fresh ids, 500 rows a batch. */
  void insert(UUID documentId, List<ExtractedCell> cells) {
    jdbcTemplate.batchUpdate(
        """
        insert into extract.raw_cell
          (id, document_id, page, section, row_idx, col_idx, raw_text, bbox)
        values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
        """,
        cells,
        BATCH_SIZE,
        (ps, cell) -> bind(ps, documentId, cell));
  }

  private static void bind(PreparedStatement ps, UUID documentId, ExtractedCell cell)
      throws SQLException {
    ps.setObject(1, UUID.randomUUID());
    ps.setObject(2, documentId);
    ps.setInt(3, cell.page());
    ps.setString(4, cell.section().code());
    ps.setInt(5, cell.row());
    ps.setInt(6, cell.col());
    ps.setString(7, cell.text());
    if (cell.bbox() == null) {
      ps.setNull(8, Types.VARCHAR);
    } else {
      ps.setString(8, json(cell.bbox()));
    }
  }

  // The handler has already rejected NaN and infinite values, so each is a valid JSON number.
  private static String json(Bbox box) {
    return "[" + box.x0() + "," + box.y0() + "," + box.x1() + "," + box.y1() + "]";
  }
}
