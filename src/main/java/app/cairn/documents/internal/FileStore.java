package app.cairn.documents.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * Files in the data directory. Every name is generated here, never taken from a client, and no path
 * leaves the documents module.
 */
interface FileStore {

  /** Creates an empty, owner-only temporary file in the data directory. */
  Path createTemp() throws IOException;

  /** Moves a temporary file atomically to a new generated name and returns that name. */
  String commit(Path temp) throws IOException;

  /**
   * Opens the stored file with the generated name for reading, without following a link. The caller
   * closes the stream.
   *
   * @throws IOException when the name is not a generated one or the file cannot be opened
   */
  InputStream open(String storageName) throws IOException;

  /** Returns true when the stored file with the generated name exists. */
  boolean exists(String storageName);

  /** Moves a temporary file atomically to an existing row's generated name whose file is gone. */
  void restore(Path temp, String storageName) throws IOException;

  /** Deletes a temporary file if it still exists. Never throws. */
  void discardTemp(Path temp);

  /** Deletes a stored file if it exists. Never throws. */
  void discardStored(String storageName);
}
