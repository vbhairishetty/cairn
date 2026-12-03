package app.cairn.documents.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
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
  // Tomcat names its part files upload_<uuid with underscores>_<counter>.tmp.
  private static final Pattern PART_NAME =
      Pattern.compile(
          "upload_[0-9a-f]{8}_[0-9a-f]{4}_[0-9a-f]{4}_[0-9a-f]{4}_[0-9a-f]{12}_[0-9]{8,}\\.tmp");
  private static final String MULTIPART_NOT_OURS =
      "cairn.documents.data-dir/multipart must be a folder owned by Cairn";
  private static final Set<PosixFilePermission> OWNER_ONLY =
      PosixFilePermissions.fromString("rw-------");
  private static final Set<PosixFilePermission> OWNER_ONLY_DIRECTORY =
      PosixFilePermissions.fromString("rwx------");

  private final Path directory;
  private final boolean posix;

  /**
   * Fails when the directory is missing or cannot be written, so a bad setting stops startup. The
   * message names the setting, not the path, which may contain the user's account name. Creates the
   * owner-only folder the servlet container buffers multipart parts in, or accepts an existing one
   * only if it is a real folder owned by this process's user.
   */
  LocalFileStore(Path directory) {
    this.directory = directory.toAbsolutePath().normalize();
    this.posix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    if (!Files.isDirectory(this.directory)) {
      throw new IllegalStateException("cairn.documents.data-dir must be an existing directory");
    }
    UserPrincipal processUser;
    try {
      Path probe = createTemp();
      processUser = Files.getOwner(probe, LinkOption.NOFOLLOW_LINKS);
      Files.delete(probe);
    } catch (IOException e) {
      // The cause is left out: its message holds the path.
      throw new IllegalStateException("cairn.documents.data-dir must be writable");
    }
    prepareMultipartDirectory(processUser);
  }

  /** Where the servlet container buffers multipart parts. */
  Path multipartDirectory() {
    return directory.resolve(MULTIPART);
  }

  /** What a startup cleanup did: files deleted, and stored PDFs with no document row (kept). */
  record Leftovers(int removed, int orphanPdfs) {}

  /**
   * Deletes what a killed process can leave behind and that was never committed: temporary uploads,
   * PDFBox scratch files and container part files. A generated PDF with no document row is only
   * counted, never deleted, so a wrong or empty database cannot remove stored files. Any other file
   * is kept.
   */
  Leftovers removeLeftovers(Set<String> knownStorageNames) {
    int removed = 0;
    int orphans = 0;
    for (Path file : regularFiles(directory)) {
      String name = file.getFileName().toString();
      if ((name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX))
          || SCRATCH_NAME.matcher(name).matches()) {
        removed += deleteQuietly(file) ? 1 : 0;
      } else if (STORED_NAME.matcher(name).matches() && !knownStorageNames.contains(name)) {
        orphans++;
      }
    }
    for (Path file : regularFiles(multipartDirectory())) {
      if (PART_NAME.matcher(file.getFileName().toString()).matches()) {
        removed += deleteQuietly(file) ? 1 : 0;
      }
    }
    return new Leftovers(removed, orphans);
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
  public InputStream open(String storageName) throws IOException {
    if (!STORED_NAME.matcher(storageName).matches()) {
      throw new IOException("not a generated storage name");
    }
    // NOFOLLOW_LINKS: a link planted at a generated name cannot point the reader elsewhere.
    return Files.newInputStream(directory.resolve(storageName), LinkOption.NOFOLLOW_LINKS);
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

  // Never follows a link and never changes a folder Cairn did not create.
  private void prepareMultipartDirectory(UserPrincipal processUser) {
    Path multipart = multipartDirectory();
    try {
      if (Files.exists(multipart, LinkOption.NOFOLLOW_LINKS)) {
        if (!Files.isDirectory(multipart, LinkOption.NOFOLLOW_LINKS)
            || !processUser.equals(Files.getOwner(multipart, LinkOption.NOFOLLOW_LINKS))) {
          throw new IllegalStateException(MULTIPART_NOT_OURS);
        }
        return;
      }
      if (posix) {
        Files.createDirectory(
            multipart, PosixFilePermissions.asFileAttribute(OWNER_ONLY_DIRECTORY));
      } else {
        Files.createDirectory(multipart);
      }
    } catch (IOException e) {
      throw new IllegalStateException(MULTIPART_NOT_OURS);
    }
  }

  private static List<Path> regularFiles(Path folder) {
    try (Stream<Path> listing = Files.list(folder)) {
      return listing.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)).toList();
    } catch (IOException e) {
      log.warn("could not list data directory errorType={}", e.getClass().getSimpleName());
      return List.of();
    }
  }

  private static FileAttribute<Set<PosixFilePermission>> ownerOnly() {
    return PosixFilePermissions.asFileAttribute(OWNER_ONLY);
  }
}
