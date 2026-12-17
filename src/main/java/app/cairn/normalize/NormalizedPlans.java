package app.cairn.normalize;

/** The normalized plans, kept in the {@code normalize} schema. */
public interface NormalizedPlans {

  /**
   * Deletes every normalized plan row, for "delete everything". Call it after {@code
   * RawCells.deleteAll}, which waits for any extraction still writing, and outside any transaction:
   * it refuses to run inside one, and deletes in its own READ COMMITTED transaction so it sees
   * every plan committed so far.
   */
  void deleteAll();
}
