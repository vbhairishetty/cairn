package app.cairn.documents;

/**
 * The configured upload limits, for messages that tell a user why a file was refused.
 *
 * @param maxBytes largest accepted file in bytes
 * @param maxPages most pages an accepted PDF may have
 */
public record UploadLimits(long maxBytes, int maxPages) {}
