package app.cairn.extract.internal;

import app.cairn.extract.RawCells;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultRawCells implements RawCells {

  private final RawCellRepository cells;

  DefaultRawCells(RawCellRepository cells) {
    this.cells = cells;
  }

  // The exclusive lock waits for every writer that already holds the shared one. Delete-everything
  // has removed and committed the document rows first, so a writer that starts later finds its
  // document gone and writes nothing.
  @Override
  @Transactional
  public void deleteAll() {
    cells.lockWritersExclusive();
    cells.deleteAll();
  }
}
