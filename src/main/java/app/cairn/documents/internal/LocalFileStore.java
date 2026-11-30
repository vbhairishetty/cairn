package app.cairn.documents.internal;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link FileStore} on the local disk. Temporary files and stored files sit side by side in the
 * data directory, so the final move is an atomic rename on one file system.
 */
final class LocalFileStore implements FileStore {

  private static final Logger log = LoggerFactory.getLogger(LocalFileStore.class);
  private static final String TEMP_PREFIX = "upload-";
  private static final String TEMP_SUFFIX = ".part";
  private static final String MULTIPART = "multipart";
  // PDFBox names its scratch files PDFBox<digits>.tmp.
  private static final Pattern SCRATCH_NAME = Pattern.compile("PDFBox[0-9]+\\.tmp");
  private static final Pattern STORED_NAME =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.pdf");
  private static final Set<PosixFilePermission> OWNER_ONLY =
      PosixFilePermissions.fromString("rw-------");
  private static final Set<PosixFilePermission> OWNER_ONLY_DIRECTORY =
      PosixFilePermissions.fromString("rwx------");

  private final Path directory;
  private final boolean posix;

  /**
   * Fails when the directory is missing or cannot be written, so a bad setting stops startup. The
   * message names the setting, not the path, which may contain the user's account name. Creates the
   * owner-only folder the servlet container buffers multipart parts in.
   */
  LocalFileStore(Path directory) {
    this.directory = directory.toAbsolutePath().normalize();
    this.posix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    if (!Files.isDirectory(this.directory)) {
      throw new IllegalStateException("cairn.documents.data-dir must be an existing directory");
    }
    try {
      Files.delete(createTemp());
      createMultipartDirectory();
    } catch (IOException e) {
      // The cause is left out: its message holds the path.
      throw new IllegalStateException("cairn.documents.data-dir must be writable");
    }
  }

  /** Where the servlet container buffers multipart parts. */
  Path multipartDirectory() {
    return directory.resolve(MULTIPART);
  }

  /**
   * Deletes what a killed process can leave behind: temporary uploads, PDFBox scratch files,
   * container part files, and generated PDF names that no document row owns. Any other file is
   * kept. Returns how many files were deleted.
   */
  int removeLeftovers(Set<String> knownStorageNames) {
    int removed = 0;
    for (Path file : regularFiles(directory)) {
      String name = file.getFileName().toString();
      boolean leftover =
          (name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX))
              || SCRATCH_NAME.matcher(name).matches()
              || (STORED_NAME.matcher(name).matches() && !knownStorageNames.contains(name));
      if (leftover && deleteQuietly(file)) {
        removed++;
      }
    }
    for (Path file : regularFiles(multipartDirectory())) {
      if (deleteQuietly(file)) {
        removed++;
      }
    }
    return removed;
  }

  @Override
  public Path createTemp() throws IOException {
    Path temp = directory.resolve(TEMP_PREFIX + UUID.randomUUID() + TEMP_SUFFIX);
    return posix ? Files.createFile(temp, ownerOnly()) : Files.createFile(temp);
  }

  @Override
  public String commit(Path temp) throws IOException {
    requireTemp(temp);
    String name = UUID.randomUUID() + ".pdf";
    try {
      Files.move(temp, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException e) {
      throw new IOException("data directory does not support atomic moves", e);
    }
    return name;
  }

  @Override
  public boolean exists(String storageName) {
    return STORED_NAME.matcher(storageName).matches()
        && Files.isRegularFile(directory.resolve(storageName));
  }

  @Override
  public void restore(Path temp, String storageName) throws IOException {
    requireTemp(temp);
    if (!STORED_NAME.matcher(storageName).matches()) {
      throw new IllegalArgumentException("not a generated storage name");
    }
    try {
      Files.move(temp, directory.resolve(storageName), StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException e) {
      throw new IOException("data directory does not support atomic moves", e);
    }
  }

  @Override
  public void discardTemp(Path temp) {
    if (isTemp(temp)) {
      deleteQuietly(temp);
    }
  }

  @Override
  public void discardStored(String storageName) {
    if (STORED_NAME.matcher(storageName).matches()) {
      deleteQuietly(directory.resolve(storageName));
    }
  }

  private boolean isTemp(Path path) {
    Path normalized = path.toAbsolutePath().normalize();
    return directory.equals(normalized.getParent())
        && normalized.getFileName().toString().endsWith(TEMP_SUFFIX);
  }

  private void requireTemp(Path path) {
    if (!isTemp(path)) {
      throw new IllegalArgumentException("not a temporary file of this store");
    }
  }

  private static boolean deleteQuietly(Path file) {
    try {
      return Files.deleteIfExists(file);
    } catch (IOException e) {
      // The name is generated, but the directory may name the user, so log the type only.
      log.warn("could not delete upload file errorType={}", e.getClass().getSimpleName());
      return false;
    }
  }

  private void createMultipartDirectory() throws IOException {
    Path multipart = multipartDirectory();
    if (!Files.isDirectory(multipart)) {
      Files.createDirectory(multipart);
    }
    if (posix) {
      Files.setPosixFilePermissions(multipart, OWNER_ONLY_DIRECTORY);
    }
  }

  private static List<Path> regularFiles(Path folder) {
    try (Stream<Path> listing = Files.list(folder)) {
      return listing.filter(Files::isRegularFile).toList();
    } catch (IOException e) {
      log.warn("could not list data directory errorType={}", e.getClass().getSimpleName());
      return List.of();
    }
  }

  private static FileAttribute<Set<PosixFilePermission>> ownerOnly() {
    return PosixFilePermissions.asFileAttribute(OWNER_ONLY);
  }
}
