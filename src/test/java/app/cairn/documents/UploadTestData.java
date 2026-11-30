package app.cairn.documents;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reads and resets the rows and files that uploads create. For tests only. */
public final class UploadTestData {

  private final JdbcClient jdbc;
  private final Path dataDir;

  UploadTestData(JdbcClient jdbc, Path dataDir) {
    this.jdbc = jdbc;
    this.dataDir = dataDir;
  }

  public Path dataDir() {
    return dataDir;
  }

  /** Deletes every job, document and file, so each test starts empty. */
  public void reset() {
    jdbc.sql("delete from jobs.job").update();
    jdbc.sql("delete from documents.document").update();
    for (Path file : files()) {
      delete(dataDir.resolve(file));
    }
    for (Path file : multipartFiles()) {
      delete(dataDir.resolve("multipart").resolve(file));
    }
  }

  /** Names of the regular files in the data directory, relative to it. */
  public List<Path> files() {
    return regularFiles(dataDir);
  }

  /** Names of the files the servlet container left in the multipart directory. */
  public List<Path> multipartFiles() {
    return regularFiles(dataDir.resolve("multipart"));
  }

  private static List<Path> regularFiles(Path directory) {
    try (Stream<Path> listing = Files.list(directory)) {
      return listing.filter(Files::isRegularFile).map(Path::getFileName).sorted().toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void delete(Path file) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public int documentCount() {
    return jdbc.sql("select count(*) from documents.document").query(Integer.class).single();
  }

  public int jobCount() {
    return jdbc.sql("select count(*) from jobs.job").query(Integer.class).single();
  }

  public List<String> storageNames() {
    return jdbc.sql("select storage_name from documents.document order by storage_name")
        .query(String.class)
        .list();
  }

  /** Every column of every document row as text, to search for values that must not be there. */
  public String documentRowsAsText() {
    return String.join(
        "\n", jdbc.sql("select d::text from documents.document d").query(String.class).list());
  }

  /** Marks a job as failed, as the worker does after a non-retryable error. */
  public void markJobFailed(UUID jobId) {
    jdbc.sql(
            """
            update jobs.job set status = 'failed', attempts = 1,
              last_error_code = 'internal_error'
            where id = :id
            """)
        .param("id", jobId)
        .update();
  }

  /** Marks a job as done, as the worker does after a successful run. */
  public void markJobDone(UUID jobId) {
    jdbc.sql("update jobs.job set status = 'done', attempts = 1 where id = :id")
        .param("id", jobId)
        .update();
  }
}
