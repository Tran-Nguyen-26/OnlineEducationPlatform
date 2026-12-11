package com.oep.worker.video;

/**
 * Thrown when the worker container's temporary directory does not have enough usable disk space
 * to safely download and transcode a video. Treated as transient so RabbitMQ retries / routes to DLQ
 * rather than falsely marking a valid video as terminally corrupt.
 */
public class InsufficientTmpSpaceException extends RuntimeException {

    private final long usableBytes;
    private final long requiredBytes;

    public InsufficientTmpSpaceException(long usableBytes, long requiredBytes) {
        super("Insufficient /tmp space for transcoding: usable=" + usableBytes + " bytes, required=" + requiredBytes + " bytes");
        this.usableBytes = usableBytes;
        this.requiredBytes = requiredBytes;
    }

    public long getUsableBytes() {
        return usableBytes;
    }

    public long getRequiredBytes() {
        return requiredBytes;
    }
}
