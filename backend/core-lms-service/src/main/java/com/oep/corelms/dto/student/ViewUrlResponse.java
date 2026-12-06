package com.oep.corelms.dto.student;

/**
 * hlsUrl: API path of the adaptive-stream master playlist when the video has been transcoded, otherwise null.
 * subtitleUrl: presigned GET URL for optional WebVTT subtitle track.
 * watermarkText: learner-identifying overlay text for Dynamic Watermark on video playback.
 */
public record ViewUrlResponse(
        String viewUrl,
        long expiresInSeconds,
        String hlsUrl,
        String subtitleUrl,
        String watermarkText) {

    public ViewUrlResponse(String viewUrl, long expiresInSeconds, String hlsUrl) {
        this(viewUrl, expiresInSeconds, hlsUrl, null, null);
    }
}
