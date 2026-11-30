package app.cairn.documents.internal;

import app.cairn.documents.StoredDocument;

/** A document row with the generated name of its file, which never leaves this module. */
record DocumentRow(StoredDocument document, String storageName) {}
