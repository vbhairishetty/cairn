package app.cairn.extract.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Deletes the temporary copies a killed application left in the extract work folder. It runs once
 * every singleton exists, which is before any lifecycle bean such as the job worker starts, so no
 * extraction is in flight. Only regular files whose names match the generated {@code
 * extract-<uuid>.part} directly in the folder are deleted; links are not followed and subfolders
 * are not entered. PDFBox's font cache is kept: it lists system font files only, holds no document
 * data, and saves each child a scan of the system fonts.
 */
@Component
class ExtractWorkFolderCleaner implements SmartInitializingSingleton {

  private static final Logger log = LoggerFactory.getLogger(ExtractWorkFolderCleaner.class);

  private final Path workDir;

  ExtractWorkFolderCleaner(ExtractProperties properties) {
    this.workDir = properties.workDir().toAbsolutePath().normalize();
  }

  @Override
  public void afterSingletonsInstantiated() {
    int removed = removeLeftovers();
    if (removed > 0) {
      log.info("removed leftover extraction work files count={}", removed);
    }
  }

  /** Deletes the leftovers and returns how many were deleted. */
  int removeLeftovers() {
    int removed = 0;
    for (Path file : leftovers()) {
      try {
        removed += Files.deleteIfExists(file) ? 1 : 0;
      } catch (IOException e) {
        // The folder may name the user; the type is enough.
        log.warn(
            "could not delete extraction work file errorType={}", e.getClass().getSimpleName());
      }
    }
    return removed;
  }

  private List<Path> leftovers() {
    if (!Files.isDirectory(workDir, LinkOption.NOFOLLOW_LINKS)) {
      return List.of();
    }
    try (Stream<Path> listing = Files.list(workDir)) {
      return listing
          .filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
          .filter(file ->
              IsolatedTextExtractor.TEMP_NAME.matcher(file.getFileName().toString()).matches())
          .toList();
    } catch (IOException e) {
      log.warn("could not list extraction work folder errorType={}", e.getClass().getSimpleName());
      return List.of();
    }
  }
}
