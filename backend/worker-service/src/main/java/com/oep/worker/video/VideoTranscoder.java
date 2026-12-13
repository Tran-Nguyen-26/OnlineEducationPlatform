package com.oep.worker.video;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs ffmpeg to turn one source video into an HLS ladder: a 720p and a 360p rendition (never upscaled beyond the
 * source), 6-second segments, one master playlist. Output layout under {@code outDir}:
 * {@code master.m3u8}, {@code v0/index.m3u8 + seg_0000.ts ...}, {@code v1/...}.
 */
@Slf4j
@Component
public class VideoTranscoder {

    private static final long TIMEOUT_MINUTES = 30;

    public void toHls(Path source, Path outDir) throws IOException, InterruptedException {
        boolean hasAudio = probe(source, "a");
        int height = sourceHeight(source);
        int top = Math.min(720, height > 0 ? height : 720);
        int low = Math.min(360, top);
        boolean single = low == top; // tiny source: one rendition is enough

        List<String> cmd = new ArrayList<>(List.of("ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-threads", "2", "-i", source.toString()));
        StringBuilder filter = new StringBuilder();
        List<String> maps = new ArrayList<>();
        StringBuilder varMap = new StringBuilder();
        if (single) {
            filter.append("[0:v]scale=-2:").append(top).append("[v0o]");
        } else {
            filter.append("[0:v]split=2[a][b];[a]scale=-2:").append(top).append("[v0o];[b]scale=-2:").append(low).append("[v1o]");
        }
        cmd.addAll(List.of("-filter_complex", filter.toString()));
        int renditions = single ? 1 : 2;
        for (int i = 0; i < renditions; i++) {
            maps.addAll(List.of("-map", "[v" + i + "o]"));
            if (hasAudio) maps.addAll(List.of("-map", "a:0"));
            varMap.append(i > 0 ? " " : "").append("v:").append(i).append(hasAudio ? ",a:" + i : "");
        }
        cmd.addAll(maps);
        cmd.addAll(List.of("-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-pix_fmt", "yuv420p",
                "-g", "48", "-keyint_min", "48", "-sc_threshold", "0"));
        for (int i = 0; i < renditions; i++) {
            cmd.addAll(List.of("-b:v:" + i, i == 0 && !single && top >= 720 ? "2500k" : (single ? "1500k" : "800k")));
        }
        if (hasAudio) cmd.addAll(List.of("-c:a", "aac", "-b:a", "128k", "-ac", "2"));
        cmd.addAll(List.of("-f", "hls", "-hls_time", "6", "-hls_playlist_type", "vod",
                "-hls_segment_filename", outDir.resolve("v%v/seg_%04d.ts").toString().replace('\\', '/'),
                "-master_pl_name", "master.m3u8", "-var_stream_map", varMap.toString(),
                outDir.resolve("v%v/index.m3u8").toString().replace('\\', '/')));
        for (int i = 0; i < renditions; i++) Files.createDirectories(outDir.resolve("v" + i));
        run(cmd);
    }

    /**
     * Probes media duration in whole seconds using ffprobe ({@code format=duration} with {@code stream=duration}
     * fallback). Returns {@code null} when unavailable, {@code N/A}, or non-positive.
     */
    public Integer probeDurationSeconds(Path source) {
        try {
            String formatOut = capture(List.of(
                    "ffprobe", "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    source.toString()));
            Integer parsed = parseDurationSeconds(formatOut);
            if (parsed != null) {
                return parsed;
            }
            String streamOut = capture(List.of(
                    "ffprobe", "-v", "error",
                    "-select_streams", "v:0",
                    "-show_entries", "stream=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    source.toString()));
            return parseDurationSeconds(streamOut);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("Failed to probe video duration for {}: {}", source, e.toString());
            return null;
        }
    }

    static Integer parseDurationSeconds(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        for (String line : raw.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || "N/A".equalsIgnoreCase(trimmed)) {
                continue;
            }
            try {
                double seconds = Double.parseDouble(trimmed);
                if (Double.isFinite(seconds) && seconds > 0) {
                    int rounded = (int) Math.round(seconds);
                    return rounded > 0 ? rounded : 1;
                }
            } catch (NumberFormatException ignored) {
                // ignore non-numeric line and continue
            }
        }
        return null;
    }

    private boolean probe(Path source, String streamType) throws IOException, InterruptedException {
        String out = capture(List.of("ffprobe", "-v", "error", "-select_streams", streamType, "-show_entries", "stream=index", "-of", "csv=p=0", source.toString()));
        return !out.isBlank();
    }

    private int sourceHeight(Path source) throws IOException, InterruptedException {
        String out = capture(List.of("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=height", "-of", "csv=p=0", source.toString()));
        try { return Integer.parseInt(out.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private String capture(List<String> cmd) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        StringBuilder tail = new StringBuilder();
        Thread drainer = drainAsync(p, tail);
        try {
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("ffprobe timed out after 60s: " + tail);
            }
            drainer.join(2000);
            if (p.exitValue() != 0) throw new IOException("ffprobe failed: " + tail);
            return tail.toString();
        } finally {
            if (p.isAlive()) p.destroyForcibly();
        }
    }

    private void run(List<String> cmd) throws IOException, InterruptedException {
        log.info("ffmpeg: {}", String.join(" ", cmd));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        StringBuilder tail = new StringBuilder();
        Thread drainer = drainAsync(p, tail);
        try {
            if (!p.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                p.destroyForcibly();
                throw new IOException("ffmpeg timed out after " + TIMEOUT_MINUTES + " minutes: " + tail);
            }
            drainer.join(2000);
            if (p.exitValue() != 0) throw new IOException("ffmpeg exited with " + p.exitValue() + ": " + tail);
        } finally {
            if (p.isAlive()) p.destroyForcibly();
        }
    }

    private static Thread drainAsync(Process p, StringBuilder tail) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[4096];
            try (var in = p.getInputStream()) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    synchronized (tail) {
                        tail.append(new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8));
                        if (tail.length() > 65536) {
                            tail.delete(0, tail.length() - 65536);
                        }
                    }
                }
            } catch (IOException ignored) {
            }
        }, "ffmpeg-drain");
        t.setDaemon(true);
        t.start();
        return t;
    }
}
