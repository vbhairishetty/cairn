package app.cairn.documents.internal;

import app.cairn.documents.DocumentException;

/** The inspector process ended in a way that says nothing about the file. Carries no data. */
final class InspectorFailedException extends DocumentException {

  private static final long serialVersionUID = 1L;

  InspectorFailedException(int exitCode) {
    super("pdf inspector failed exitCode=" + exitCode);
  }

  /** The process could not be started at all. */
  InspectorFailedException() {
    super("pdf inspector could not start");
  }
}
