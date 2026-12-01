package app.cairn.web.internal;

import java.util.UUID;

/** JSON body of a successful {@code POST /api/v1/documents}. */
record UploadResponse(UUID documentId, UUID jobId) {}
