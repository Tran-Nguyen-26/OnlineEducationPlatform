package com.oep.worker.video;

import com.oep.coremodel.entity.course.LessonContent;
import com.oep.coremodel.enums.TranscodeStatus;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.event.VideoTranscodeRequestedEvent;
import com.oep.worker.repository.LessonContentRepository;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class Wave2TranscodeDurationTest {

    private static org.springframework.transaction.support.TransactionTemplate stubTx() {
        return new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.transaction.PlatformTransactionManager() {
                    @Override
                    public org.springframework.transaction.TransactionStatus getTransaction(
                            org.springframework.transaction.TransactionDefinition definition) {
                        return new org.springframework.transaction.support.SimpleTransactionStatus();
                    }

                    @Override
                    public void commit(org.springframework.transaction.TransactionStatus status) {}

                    @Override
                    public void rollback(org.springframework.transaction.TransactionStatus status) {}
                });
    }

    private static boolean ffprobeAvailable() {
        try {
            Process p = new ProcessBuilder("ffprobe", "-version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void parseDurationSecondsHandlesDecimalsAndNaGracefully() {
        assertThat(VideoTranscoder.parseDurationSeconds("8.040000\n")).isEqualTo(8);
        assertThat(VideoTranscoder.parseDurationSeconds("N/A\n")).isNull();
        assertThat(VideoTranscoder.parseDurationSeconds("   \n")).isNull();
        assertThat(VideoTranscoder.parseDurationSeconds("not-a-number")).isNull();
        assertThat(VideoTranscoder.parseDurationSeconds("0.000000")).isNull();
    }

    @Test
    void probeDurationSecondsReadsRealMp4AndReturnsNullOnMissingFile(@TempDir Path dir) throws Exception {
        VideoTranscoder transcoder = new VideoTranscoder();
        assertThat(transcoder.probeDurationSeconds(dir.resolve("missing.mp4"))).isNull();

        Assumptions.assumeTrue(ffprobeAvailable(), "ffprobe not installed");
        Path source = dir.resolve("sample.mp4");
        Process gen = new ProcessBuilder("ffmpeg", "-y", "-loglevel", "error",
                "-f", "lavfi", "-i", "testsrc=duration=5:size=320x240:rate=25",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", source.toString())
                .redirectErrorStream(true).start();
        gen.getInputStream().readAllBytes();
        Assumptions.assumeTrue(gen.waitFor(30, TimeUnit.SECONDS) && gen.exitValue() == 0, "ffmpeg failed to generate sample");

        Integer duration = transcoder.probeDurationSeconds(source);
        assertThat(duration).isNotNull().isBetween(4, 6);
    }

    @Test
    void transcodeListenerUploadsToVersionedPrefixPersistsDurationAndCleansPreviousPrefix() throws Exception {
        S3Client s3 = mock(S3Client.class);
        VideoTranscoder transcoder = mock(VideoTranscoder.class);
        LessonContentRepository contents = mock(LessonContentRepository.class);
        TranscodeListener listener = new TranscodeListener(s3, transcoder, contents, stubTx());
        ReflectionTestUtils.setField(listener, "bucket", "oep-content");

        UUID contentId = UUID.randomUUID();
        LessonContent content = new LessonContent();
        content.setId(contentId);
        content.setObjectKey("lesson-contents/v2/video.mp4");
        content.setUploadStatus(UploadStatus.AVAILABLE);
        content.setHlsPrefix("hls/" + contentId + "/prev-uuid");

        when(contents.findById(contentId)).thenReturn(Optional.of(content));
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(inv ->
                new ResponseInputStream<>(GetObjectResponse.builder().build(),
                        new ByteArrayInputStream("mp4-bytes".getBytes(StandardCharsets.UTF_8))));
        when(transcoder.probeDurationSeconds(any(Path.class))).thenReturn(142);
        doAnswer(inv -> {
            Path out = inv.getArgument(1);
            Files.createDirectories(out.resolve("v0"));
            Files.writeString(out.resolve("v0/index.m3u8"), "#EXTM3U\n");
            Files.writeString(out.resolve("master.m3u8"), "#EXTM3U\n");
            return null;
        }).when(transcoder).toHls(any(Path.class), any(Path.class));
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(
                ListObjectsV2Response.builder()
                        .contents(S3Object.builder().key("hls/" + contentId + "/prev-uuid/master.m3u8").build())
                        .isTruncated(false)
                        .build());

        listener.onTranscodeRequested(new VideoTranscodeRequestedEvent(contentId, "lesson-contents/v2/video.mp4", Instant.now()));

        assertThat(content.getTranscodeStatus()).isEqualTo(TranscodeStatus.READY);
        assertThat(content.getDurationSeconds()).isEqualTo(142);
        assertThat(content.getHlsPrefix())
                .startsWith("hls/" + contentId + "/")
                .isNotEqualTo("hls/" + contentId + "/prev-uuid");
        verify(s3, atLeast(2)).putObject(
                argThat((PutObjectRequest r) -> r.key().startsWith(content.getHlsPrefix() + "/")),
                any(RequestBody.class));
        verify(s3).deleteObjects(any(DeleteObjectsRequest.class));
    }

    @Test
    void transcodeListenerSkipsUploadWhenObjectKeyChangedOrDeleting() throws Exception {
        S3Client s3 = mock(S3Client.class);
        VideoTranscoder transcoder = mock(VideoTranscoder.class);
        LessonContentRepository contents = mock(LessonContentRepository.class);
        TranscodeListener listener = new TranscodeListener(s3, transcoder, contents, stubTx());
        ReflectionTestUtils.setField(listener, "bucket", "oep-content");

        UUID contentId = UUID.randomUUID();
        LessonContent content = new LessonContent();
        content.setId(contentId);
        content.setObjectKey("lesson-contents/v2/newer.mp4");
        content.setUploadStatus(UploadStatus.AVAILABLE);

        when(contents.findById(contentId)).thenReturn(Optional.of(content));
        when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(inv ->
                new ResponseInputStream<>(GetObjectResponse.builder().build(),
                        new ByteArrayInputStream("old-mp4".getBytes(StandardCharsets.UTF_8))));

        // Stale event with old objectKey must not upload or overwrite READY
        listener.onTranscodeRequested(new VideoTranscodeRequestedEvent(contentId, "lesson-contents/v1/old.mp4", Instant.now()));
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        assertThat(content.getHlsPrefix()).isNull();

        // Deleting content must also skip upload
        content.setObjectKey("lesson-contents/v2/newer.mp4");
        content.setUploadStatus(UploadStatus.DELETING);
        listener.onTranscodeRequested(new VideoTranscodeRequestedEvent(contentId, "lesson-contents/v2/newer.mp4", Instant.now()));
        verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }
}
