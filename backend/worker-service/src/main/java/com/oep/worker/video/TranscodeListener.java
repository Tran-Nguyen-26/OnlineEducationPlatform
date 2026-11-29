package com.oep.worker.video;

import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.TranscodeStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.event.VideoTranscodeRequestedEvent;
import com.oep.worker.repository.LessonContentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Consumes "video.transcode": downloads the original, probes duration, builds the HLS ladder with ffmpeg,
 * uploads it under a versioned {@code hls/{contentId}/{uuid}/} prefix and records READY (or FAILED, which an admin
 * can retry from the UI). One video at a time per worker instance (prefetch 1): transcoding is CPU heavy.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TranscodeListener {

    private final S3Client s3;
    private final VideoTranscoder transcoder;
    private final LessonContentRepository contents;
    private final TransactionTemplate tx;

    @Value("${oep.storage.bucket}")
    private String bucket;

    @RabbitListener(queues = MessagingConstants.QUEUE_VIDEO, containerFactory = "videoListenerFactory")
    public void onTranscodeRequested(VideoTranscodeRequestedEvent event) {
        log.info("Transcoding content {} ({})", event.contentId(), event.objectKey());
        setStatus(event.contentId(), TranscodeStatus.PROCESSING);
        Path work = null;
        try {
            work = Files.createTempDirectory("oep-transcode-");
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
            upload(out, prefix);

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
            log.info("Content {} is ready for adaptive streaming at {}", event.contentId(), prefix);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            setStatus(event.contentId(), TranscodeStatus.FAILED);
            throw new IllegalStateException("Transcoding interrupted for " + event.contentId(), ie);
        } catch (software.amazon.awssdk.core.exception.SdkException | org.springframework.dao.DataAccessException transientEx) {
            log.error("Transient error transcoding {} (will retry/DLQ): {}", event.contentId(), transientEx.toString());
            setStatus(event.contentId(), TranscodeStatus.FAILED);
            throw transientEx;
        } catch (Exception e) {
            // Terminal media error (corrupt source file): mark FAILED and ACK so admin can replace/re-upload
            log.error("Transcoding of {} failed terminally: {}", event.contentId(), e.toString());
            setStatus(event.contentId(), TranscodeStatus.FAILED);
        } finally {
            if (work != null) deleteQuietly(work);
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

    private void upload(Path outDir, String prefix) throws IOException {
        List<Path> filesToUpload;
        try (Stream<Path> files = Files.walk(outDir)) {
            filesToUpload = files.filter(Files::isRegularFile)
                    .sorted((a, b) -> {
                        boolean aMaster = a.getFileName().toString().equals("master.m3u8");
                        boolean bMaster = b.getFileName().toString().equals("master.m3u8");
                        return Boolean.compare(aMaster, bMaster); // upload segments & variants before master.m3u8
                    })
                    .toList();
        }
        for (Path f : filesToUpload) {
            String rel = outDir.relativize(f).toString().replace('\\', '/');
            String type = rel.endsWith(".m3u8") ? "application/vnd.apple.mpegurl" : rel.endsWith(".ts") ? "video/mp2t" : "application/octet-stream";
            s3.putObject(PutObjectRequest.builder().bucket(bucket).key(prefix + "/" + rel).contentType(type).build(), RequestBody.fromFile(f));
        }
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
