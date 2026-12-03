package app.cairn.extract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.cairn.CairnApplication;
import app.cairn.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** Criterion 1: the shape and checks of {@code extract.raw_cell}. */
@SpringBootTest(classes = CairnApplication.class)
@Import(TestcontainersConfiguration.class)
@Transactional
class RawCellMigrationIT {

  @Autowired private JdbcClient jdbc;

  @Test
  void migrationCreatesRawCellWithTheDesignColumns() {
    List<String> columns =
        jdbc.sql(
                """
                select column_name || ' ' || data_type || ' ' || is_nullable
                from information_schema.columns
                where table_schema = 'extract' and table_name = 'raw_cell'
                order by ordinal_position
                """)
            .query(String.class)
            .list();

    assertThat(columns)
        .containsExactly(
            "id uuid NO",
            "document_id uuid NO",
            "page integer NO",
            "section text NO",
            "row_idx integer NO",
            "col_idx integer NO",
            "raw_text text NO",
            "bbox jsonb YES");
  }

  @Test
  void idIsThePrimaryKey() {
    String definition = constraint("p");

    assertThat(definition).isEqualTo("PRIMARY KEY (id)");
  }

  @Test
  void positionIsUniquePerDocument() {
    String definition = constraint("u");

    assertThat(definition).isEqualTo("UNIQUE (document_id, page, section, row_idx, col_idx)");
  }

  @Test
  void hasNoForeignKey() {
    int foreignKeys =
        jdbc.sql(
                """
                select count(*) from pg_constraint
                where conrelid = 'extract.raw_cell'::regclass and contype = 'f'
                """)
            .query(Integer.class)
            .single();

    assertThat(foreignKeys).isZero();
  }

  @Test
  void documentIdIsIndexed() {
    List<String> definitions =
        jdbc.sql(
                """
                select indexdef from pg_indexes
                where schemaname = 'extract' and tablename = 'raw_cell'
                """)
            .query(String.class)
            .list();

    assertThat(definitions).anyMatch(def -> def.endsWith("USING btree (document_id)"));
  }

  @Test
  void validRowIsAccepted() {
    insert(1, "services", 0, 0, "FAKE-CELL", "[1.0, 2.0, 3.0, 4.0]");

    assertThat(jdbc.sql("select count(*) from extract.raw_cell").query(Integer.class).single())
        .isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "header",
        "important_questions",
        "services",
        "excluded_services",
        "coverage_examples",
        "other"
      })
  void everyDesignSectionIsAccepted(String section) {
    insert(1, section, 0, 0, "FAKE-CELL", null);

    assertThat(jdbc.sql("select count(*) from extract.raw_cell").query(Integer.class).single())
        .isEqualTo(1);
  }

  @ParameterizedTest
  @CsvSource({
    "0, services, 0, 0, raw_cell_page_check",
    "51, services, 0, 0, raw_cell_page_check",
    "50, footer, 0, 0, raw_cell_section_check",
    "50, services, -1, 0, raw_cell_row_idx_check",
    "50, services, 10000, 0, raw_cell_row_idx_check",
    "50, services, 9999, -1, raw_cell_col_idx_check",
    "50, services, 9999, 100, raw_cell_col_idx_check"
  })
  void outOfRangeValuesAreRejected(int page, String section, int row, int col, String check) {
    assertThatThrownBy(() -> insert(page, section, row, col, "FAKE-CELL", null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining(check);
  }

  @Test
  void boundaryValuesAreAccepted() {
    insert(50, "other", 9999, 99, "FAKE-CELL", null);

    assertThat(jdbc.sql("select count(*) from extract.raw_cell").query(Integer.class).single())
        .isEqualTo(1);
  }

  private String constraint(String type) {
    return jdbc.sql(
            """
            select pg_get_constraintdef(oid) from pg_constraint
            where conrelid = 'extract.raw_cell'::regclass and contype = cast(:type as "char")
            """)
        .param("type", type)
        .query(String.class)
        .single();
  }

  private void insert(int page, String section, int row, int col, String text, String bbox) {
    jdbc.sql(
            """
            insert into extract.raw_cell
              (id, document_id, page, section, row_idx, col_idx, raw_text, bbox)
            values (:id, :documentId, :page, :section, :row, :col, :text, cast(:bbox as jsonb))
            """)
        .param("id", UUID.randomUUID())
        .param("documentId", UUID.randomUUID())
        .param("page", page)
        .param("section", section)
        .param("row", row)
        .param("col", col)
        .param("text", text)
        .param("bbox", bbox)
        .update();
  }
}
