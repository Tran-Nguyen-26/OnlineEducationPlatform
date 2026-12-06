package com.oep.worker.video;

import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.TranscodeStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.event.VideoTranscodeRequestedEvent;
import com.oep.worker.repository.LessonContentRepository;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToLongFunction;
import java.util.stream.Stream;

/**
 * Consumes "video.transcode": verifies /tmp usable disk space, downloads the original, probes duration,
 * builds the HLS ladder with ffmpeg, uploads .ts segments and variant playlists in parallel (4-8 threads),
 * uploads master.m3u8 last under a versioned {@code hls/{contentId}/{uuid}/} prefix, and records READY.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TranscodeListener {

    static final int MIN_UPLOAD_CONCURRENCY = 4;
    static final int MAX_UPLOAD_CONCURRENCY = 8;
    static final long DEFAULT_TMP_MIN_FREE_BYTES = 512L * 1024 * 1024; // 512 MiB safety floor
    static final long EXTRA_WORKING_HEADROOM_BYTES = 256L * 1024 * 1024; // 256 MiB headroom above 3x source

    private final S3Client s3;
    private final VideoTranscoder transcoder;
    private final LessonContentRepository contents;
    private final TransactionTemplate tx;

    @Autowired(required = false)
    private MeterRegistry meters;

    @Value("${oep.storage.bucket}")
    private String bucket;

    @Value("${oep.video.upload-concurrency:6}")
    private int uploadConcurrency = 6;

    @Value("${oep.video.tmp-min-free-bytes:536870912}")
    private long tmpMinFreeBytes = DEFAULT_TMP_MIN_FREE_BYTES;

    private ToLongFunction<Path> diskSpaceProbe = TranscodeListener::usableDiskSpace;
    private volatile ExecutorService uploadExecutor;

    @PostConstruct
    void initMetricsAndPool() {
        ensureUploadExecutor();
        if (meters != null) {
            meters.gauge("oep.worker.tmp.free.bytes", this, l -> l.probeTmpFreeBytes());
        }
    }

    @PreDestroy
    void shutdownPool() {
        ExecutorService exec = uploadExecutor;
        if (exec != null) {
            exec.shutdownNow();
        }
    }

    /** Package-private hook for deterministic disk-space guard unit testing. */
    void setDiskSpaceProbe(ToLongFunction<Path> probe) {
        this.diskSpaceProbe = probe;
    }

    /** Package-private hook for unit testing concurrency & floor config. */
    void configureScaleSettings(int concurrency, long minFreeBytes, MeterRegistry registry) {
        this.uploadConcurrency = concurrency;
        this.tmpMinFreeBytes = minFreeBytes;
        this.meters = registry;
        ExecutorService prev = this.uploadExecutor;
        this.uploadExecutor = null;
        if (prev != null) {
            prev.shutdownNow();
        }
    }

    int effectiveUploadConcurrency() {
        return Math.max(MIN_UPLOAD_CONCURRENCY, Math.min(MAX_UPLOAD_CONCURRENCY, uploadConcurrency));
    }

    private ExecutorService ensureUploadExecutor() {
        ExecutorService exec = uploadExecutor;
        if (exec != null && !exec.isShutdown()) {
            return exec;
        }
        synchronized (this) {
            if (uploadExecutor == null || uploadExecutor.isShutdown()) {
                int threads = effectiveUploadConcurrency();
                AtomicInteger seq = new AtomicInteger(1);
                uploadExecutor = Executors.newFixedThreadPool(threads, r -> {
                    Thread t = new Thread(r, "hls-upload-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                });
            }
            return uploadExecutor;
        }
    }

    private double probeTmpFreeBytes() {
        try {
            Path tmpDir = Path.of(System.getProperty("java.io.tmpdir", "/tmp"));
            return (double) diskSpaceProbe.applyAsLong(tmpDir);
        } catch (RuntimeException ignored) {
            return -1d;
        }
    }

    private static long usableDiskSpace(Path dir) {
        try {
            return Files.getFileStore(dir).getUsableSpace();
        } catch (IOException e) {
            return Long.MAX_VALUE;
        }
    }

    @RabbitListener(queues = MessagingConstants.QUEUE_VIDEO, containerFactory = "videoListenerFactory")
    public void onTranscodeRequested(VideoTranscodeRequestedEvent event) {
        log.info("Transcoding content {} ({})", event.contentId(), event.objectKey());
        setStatus(event.contentId(), TranscodeStatus.PROCESSING);
        Path work = null;
        try {
            work = Files.createTempDirectory("oep-transcode-");
            guardTmpDiskSpace(work, event.objectKey());

            Path source = work.resolve("source");
            try (var in = s3.getObject(GetObjectRequest.builder().bucket(bucket).key(event.objectKey()).build())) {
                Files.copy(in, source);
            }
            Integer probedDuration = transcoder.probeDurationSeconds(source);
            Path out = work.resolve("hls");
            Files.createDirectories(out);
            transcoder.toHls(source, out);

            if (!shouldUpload(event)) {
                log.info("Skipping HLS upload for stale or deleting content {} ({})",
                        event.contentId(), event.objectKey());
                return;
            }

            String prefix = "hls/" + event.contentId() + "/" + UUID.randomUUID();
            int uploadedCount = upload(out, prefix);

            CommitResult result = commitReady(event, prefix, probedDuration);
            if (!result.committed()) {
                log.info("Content {} changed during HLS upload; cleaning up orphan prefix {}",
                        event.contentId(), prefix);
                deletePrefix(prefix);
                return;
            }
            if (result.previousPrefix() != null
                    && !result.previousPrefix().equals(prefix)
                    && result.previousPrefix().startsWith("hls/")) {
                deletePrefix(result.previousPrefix());
            }
            recordTranscodeOutcome("ready", uploadedCount);
            log.info("Content {} is ready for adaptive streaming at {} ({} objects uploaded)",
                    event.contentId(), prefix, uploadedCount);
        } catch (InsufficientTmpSpaceException diskEx) {
            log.error("Insufficient /tmp space for transcoding {} (will retry/DLQ): {}", event.contentId(), diskEx.getMessage());
            recordTranscodeOutcome("disk_full", 0);
            setStatus(event.contentId(), TranscodeStatus.FAILED);
            throw diskEx;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            recordTranscodeOutcome("failed", 0);
            setStatus(event.contentId(), TranscodeStatus.FAILED);
            throw new IllegalStateException("Transcoding interrupted for " + event.contentId(), ie);
        } catch (software.amazon.awssdk.core.exception.SdkException | org.springframework.dao.DataAccessException transientEx) {
            log.error("Transient error transcoding {} (will retry/DLQ): {}", event.contentId(), transientEx.toString());
            recordTranscodeOutcome("failed", 0);
            setStatus(event.contentId(), TranscodeStatus.FAILED);
            throw transientEx;
        } catch (Exception e) {
            // Terminal media error (corrupt source file): mark FAILED and ACK so admin can replace/re-upload
            log.error("Transcoding of {} failed terminally: {}", event.contentId(), e.toString());
            recordTranscodeOutcome("failed", 0);
            setStatus(event.contentId(), TranscodeStatus.FAILED);
        } finally {
            if (work != null) deleteQuietly(work);
        }
    }

    private void guardTmpDiskSpace(Path workDir, String objectKey) {
        long sourceBytes = 0L;
        try {
            var head = s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(objectKey).build());
            if (head != null && head.contentLength() != null && head.contentLength() > 0) {
                sourceBytes = head.contentLength();
            }
        } catch (RuntimeException ignored) {
            // Fallback to static floor when headObject is unavailable (e.g. unit test mocks)
        }
        long requiredBytes = sourceBytes > 0
                ? Math.max(tmpMinFreeBytes, sourceBytes * 3L + EXTRA_WORKING_HEADROOM_BYTES)
                : tmpMinFreeBytes;
        long usableBytes = diskSpaceProbe.applyAsLong(workDir);
        if (usableBytes < requiredBytes) {
            throw new InsufficientTmpSpaceException(usableBytes, requiredBytes);
        }
    }

    private void recordTranscodeOutcome(String outcome, int segmentsUploaded) {
        if (meters == null) {
            return;
        }
        meters.counter("oep.video.transcode", "outcome", outcome).increment();
        if (segmentsUploaded > 0) {
            meters.counter("oep.video.transcode.segments.uploaded").increment(segmentsUploaded);
        }
    }

    private record CommitResult(boolean committed, String previousPrefix) {}

    private boolean shouldUpload(VideoTranscodeRequestedEvent event) {
        Boolean ok = tx.execute(s -> contents.findById(event.contentId())
                .map(c -> event.objectKey() != null
                        && event.objectKey().equals(c.getObjectKey())
                        && c.getUploadStatus() != UploadStatus.DELETING)
                .orElse(false));
        return Boolean.TRUE.equals(ok);
    }

    private CommitResult commitReady(VideoTranscodeRequestedEvent event, String prefix, Integer probedDuration) {
        CommitResult res = tx.execute(s -> contents.findById(event.contentId())
                .map(c -> {
                    if (event.objectKey() == null
                            || !event.objectKey().equals(c.getObjectKey())
                            || c.getUploadStatus() == UploadStatus.DELETING) {
                        return new CommitResult(false, null);
                    }
                    String prev = c.getHlsPrefix();
                    c.setTranscodeStatus(TranscodeStatus.READY);
                    c.setHlsPrefix(prefix);
                    if (probedDuration != null && probedDuration > 0) {
                        c.setDurationSeconds(probedDuration);
                    }
                    contents.save(c);
                    return new CommitResult(true, prev);
                })
                .orElse(new CommitResult(false, null)));
        return res == null ? new CommitResult(false, null) : res;
    }

    /**
     * Uploads all .ts segments and variant playlists in parallel using a bounded thread pool (4-8 threads),
     * then uploads master.m3u8 LAST so clients never observe a master playlist referencing missing segments.
     */
    int upload(Path outDir, String prefix) throws IOException {
        List<Path> segmentAndVariantFiles = new ArrayList<>();
        List<Path> masterPlaylists = new ArrayList<>();
        try (Stream<Path> files = Files.walk(outDir)) {
            files.filter(Files::isRegularFile).forEach(f -> {
                if ("master.m3u8".equals(f.getFileName().toString())) {
                    masterPlaylists.add(f);
                } else {
                    segmentAndVariantFiles.add(f);
                }
            });
        }

        ExecutorService pool = ensureUploadExecutor();
        List<CompletableFuture<Void>> futures = new ArrayList<>(segmentAndVariantFiles.size());
        for (Path f : segmentAndVariantFiles) {
            futures.add(CompletableFuture.runAsync(() -> putSingleFile(outDir, prefix, f), pool));
        }

        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        } catch (CompletionException ce) {
            futures.forEach(ft -> ft.cancel(true));
            Throwable cause = ce.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof IOException ioe) {
                throw ioe;
            }
            throw new IOException("Parallel HLS segment upload failed", cause);
        }

        for (Path master : masterPlaylists) {
            putSingleFile(outDir, prefix, master);
        }
        return segmentAndVariantFiles.size() + masterPlaylists.size();
    }

    private void putSingleFile(Path outDir, String prefix, Path file) {
        String rel = outDir.relativize(file).toString().replace('\\', '/');
        String type = rel.endsWith(".m3u8")
                ? "application/vnd.apple.mpegurl"
                : rel.endsWith(".ts") ? "video/mp2t" : "application/octet-stream";
        s3.putObject(
                PutObjectRequest.builder().bucket(bucket).key(prefix + "/" + rel).contentType(type).build(),
                RequestBody.fromFile(file));
    }

    private void deletePrefix(String prefix) {
        if (prefix == null || !prefix.startsWith("hls/")) {
            return;
        }
        String normalized = prefix.endsWith("/") ? prefix : prefix + "/";
        try {
            String continuationToken = null;
            do {
                var res = s3.listObjectsV2(ListObjectsV2Request.builder()
                        .bucket(bucket)
                        .prefix(normalized)
                        .continuationToken(continuationToken)
                        .build());
                var objects = res.contents();
                if (objects != null && !objects.isEmpty()) {
                    var ids = objects.stream()
                            .map(S3Object::key)
                            .map(k -> ObjectIdentifier.builder().key(k).build())
                            .toList();
                    s3.deleteObjects(DeleteObjectsRequest.builder()
                            .bucket(bucket)
                            .delete(Delete.builder().objects(ids).quiet(true).build())
                            .build());
                }
                continuationToken = Boolean.TRUE.equals(res.isTruncated()) ? res.nextContinuationToken() : null;
            } while (continuationToken != null);
        } catch (RuntimeException ex) {
            log.warn("Failed to clean up previous HLS prefix {}: {}", prefix, ex.toString());
        }
    }

    private void setStatus(UUID contentId, TranscodeStatus status) {
        tx.executeWithoutResult(s -> contents.findById(contentId).ifPresent((LessonContent c) -> {
            if (c.getUploadStatus() != UploadStatus.DELETING) {
                c.setTranscodeStatus(status);
                contents.save(c);
            }
        }));
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) { /* best effort */ }
    }
}
