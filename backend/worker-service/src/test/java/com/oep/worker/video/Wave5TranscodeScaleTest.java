package com.oep.worker.video;

import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.TranscodeStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.event.VideoTranscodeRequestedEvent;
import com.oep.worker.repository.LessonContentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Wave5TranscodeScaleTest {

    @TempDir
    Path tempDir;

    @Test
    void uploadsTsSegmentsInParallelAndMasterPlaylistLast() throws Exception {
        S3Client s3 = mock(S3Client.class);
        VideoTranscoder transcoder = mock(VideoTranscoder.class);
        LessonContentRepository repo = mock(LessonContentRepository.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();

        TranscodeListener listener = new TranscodeListener(s3, transcoder, repo, tx);
        ReflectionTestUtils.setField(listener, "bucket", "oep-test");
        listener.configureScaleSettings(6, 1024L, meters);

        Path v0 = tempDir.resolve("v0");
        Files.createDirectories(v0);
        for (int i = 0; i < 12; i++) {
            Files.writeString(v0.resolve(String.format("seg_%04d.ts", i)), "ts-bytes-" + i);
        }
        Files.writeString(v0.resolve("index.m3u8"), "#EXTM3U");
        Files.writeString(tempDir.resolve("master.m3u8"), "#EXTM3U\n#EXT-X-STREAM-INF");

        List<String> uploadOrder = Collections.synchronizedList(new ArrayList<>());
        Set<String> workerThreads = ConcurrentHashMap.newKeySet();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenAnswer(inv -> {
            PutObjectRequest req = inv.getArgument(0);
            if (!req.key().endsWith("master.m3u8")) {
                workerThreads.add(Thread.currentThread().getName());
                Thread.sleep(15);
            }
            uploadOrder.add(req.key());
            return PutObjectResponse.builder().build();
        });

        int count = listener.upload(tempDir, "hls/test/run1");

        assertEquals(14, count);
        assertEquals(14, uploadOrder.size());
        assertEquals("hls/test/run1/master.m3u8", uploadOrder.get(uploadOrder.size() - 1));
        assertTrue(workerThreads.size() >= 2, "Expected parallel uploads across multiple pool threads, saw: " + workerThreads);
        assertEquals(6, listener.effectiveUploadConcurrency());
        listener.shutdownPool();
    }

    @Test
    void guardsInsufficientTmpDiskSpaceAsTransientAndIncrementsMetric() {
        S3Client s3 = mock(S3Client.class);
        VideoTranscoder transcoder = mock(VideoTranscoder.class);
        LessonContentRepository repo = mock(LessonContentRepository.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();

        UUID contentId = UUID.randomUUID();
        LessonContent content = new LessonContent();
        content.setId(contentId);
        content.setUploadStatus(UploadStatus.AVAILABLE);
        when(repo.findById(contentId)).thenReturn(Optional.of(content));
        doAnswer(inv -> {
            Consumer<?> action = inv.getArgument(0);
            action.accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        when(tx.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(null);
        });

        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(300L * 1024 * 1024).build());

        TranscodeListener listener = new TranscodeListener(s3, transcoder, repo, tx);
        ReflectionTestUtils.setField(listener, "bucket", "oep-test");
        listener.configureScaleSettings(6, 512L * 1024 * 1024, meters);
        // Simulate only 100 MiB usable on /tmp while 300 MiB source requires > 1 GiB working space
        listener.setDiskSpaceProbe(path -> 100L * 1024 * 1024);

        InsufficientTmpSpaceException ex = assertThrows(
                InsufficientTmpSpaceException.class,
                () -> listener.onTranscodeRequested(
                        new VideoTranscodeRequestedEvent(contentId, "lesson-contents/big.mp4", java.time.Instant.now())));

        assertEquals(100L * 1024 * 1024, ex.getUsableBytes());
        assertTrue(ex.getRequiredBytes() >= 300L * 1024 * 1024 * 3L);
        assertEquals(TranscodeStatus.FAILED, content.getTranscodeStatus());
        assertEquals(1.0, meters.counter("oep.video.transcode", "outcome", "disk_full").count());
        verify(s3, never()).getObject(any(software.amazon.awssdk.services.s3.model.GetObjectRequest.class));
        listener.shutdownPool();
    }
}
