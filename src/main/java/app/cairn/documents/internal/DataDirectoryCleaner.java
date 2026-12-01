package app.cairn.documents.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Removes never-committed files a killed process left in the data directory, and counts stored
 * files that have no document row without deleting them. It runs once all beans exist (so Flyway
 * has migrated) and before the web server takes requests, so no upload is in flight.
 */
@Component
class DataDirectoryCleaner implements SmartInitializingSingleton {

  private static final Logger log = LoggerFactory.getLogger(DataDirectoryCleaner.class);

  private final LocalFileStore files;
  private final DocumentRepository repository;
  // Written once at startup on the main thread; read by tests.
  private volatile LocalFileStore.Leftovers lastResult;

  DataDirectoryCleaner(LocalFileStore files, DocumentRepository repository) {
    this.files = files;
    this.repository = repository;
  }

  @Override
  public void afterSingletonsInstantiated() {
    LocalFileStore.Leftovers result = files.removeLeftovers(repository.storageNames());
    lastResult = result;
    if (result.removed() > 0) {
      log.info("removed leftover upload files count={}", result.removed());
    }
    if (result.orphanPdfs() > 0) {
      log.warn("stored files without a document row were kept count={}", result.orphanPdfs());
    }
  }

  /** The result of the last cleanup, or null before startup. */
  LocalFileStore.Leftovers lastResult() {
    return lastResult;
  }
}
