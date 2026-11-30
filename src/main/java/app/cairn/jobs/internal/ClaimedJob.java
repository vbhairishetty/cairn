package app.cairn.jobs.internal;

import app.cairn.jobs.JobType;
import java.time.Instant;
import java.util.UUID;

/** A job this worker holds the lease for; {@code workerId} and {@code lockedAt} fence updates. */
public record ClaimedJob(
    UUID id, JobType type, UUID documentId, int attempt, String workerId, Instant lockedAt) {}
