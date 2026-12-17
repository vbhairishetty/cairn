package app.cairn.extract.internal;

import app.cairn.extract.CellSection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reads {@code extract.raw_cell} back for assertions, in position order. */
final class RawCellRows {

  private static final String ORDER = " order by page, section, row_idx, col_idx";

  private RawCellRows() {}

  static List<ExtractedCell> cells(JdbcClient jdbc, UUID documentId) {
    return jdbc.sql(
            """
            select page, section, row_idx, col_idx, raw_text,
              (bbox->>0)::float8 as x0, (bbox->>1)::float8 as y0,
              (bbox->>2)::float8 as x1, (bbox->>3)::float8 as y1, bbox is null as no_bbox
            from extract.raw_cell where document_id = :id
            """
                + ORDER)
        .param("id", documentId)
        .query((rs, n) ->
            new ExtractedCell(
                rs.getInt("page"),
                CellSection.valueOf(rs.getString("section").toUpperCase(Locale.ROOT)),
                rs.getInt("row_idx"),
                rs.getInt("col_idx"),
                rs.getString("raw_text"),
                rs.getBoolean("no_bbox")
                    ? null
                    : new Bbox(
                        rs.getDouble("x0"),
                        rs.getDouble("y0"),
                        rs.getDouble("x1"),
                        rs.getDouble("y1"))))
        .list();
  }

  static List<UUID> ids(JdbcClient jdbc, UUID documentId) {
    return jdbc.sql("select id from extract.raw_cell where document_id = :id" + ORDER)
        .param("id", documentId)
        .query(UUID.class)
        .list();
  }

  static List<String> bboxTexts(JdbcClient jdbc, UUID documentId) {
    return jdbc.sql("select bbox::text from extract.raw_cell where document_id = :id" + ORDER)
        .param("id", documentId)
        .query((rs, n) -> rs.getString(1))
        .list();
  }

  static int count(JdbcClient jdbc) {
    return jdbc.sql("select count(*) from extract.raw_cell").query(Integer.class).single();
  }

  static int count(JdbcClient jdbc, UUID documentId) {
    return jdbc.sql("select count(*) from extract.raw_cell where document_id = :id")
        .param("id", documentId)
        .query(Integer.class)
        .single();
  }
}
