package app.cairn.documents.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Removes files a killed process left in the data directory. It runs once all beans exist (so
 * Flyway has migrated) and before the web server takes requests, so no upload is in flight.
 */
@Component
class DataDirectoryCleaner implements SmartInitializingSingleton {

  private static final Logger log = LoggerFactory.getLogger(DataDirectoryCleaner.class);

  private final LocalFileStore files;
  private final DocumentRepository repository;

  DataDirectoryCleaner(LocalFileStore files, DocumentRepository repository) {
    this.files = files;
    this.repository = repository;
  }

  @Override
  public void afterSingletonsInstantiated() {
    int removed = files.removeLeftovers(repository.storageNames());
    if (removed > 0) {
      log.info("removed leftover upload files count={}", removed);
    }
  }
}
