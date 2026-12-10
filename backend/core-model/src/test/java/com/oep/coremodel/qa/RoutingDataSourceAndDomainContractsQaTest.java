package com.oep.coremodel.qa;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.datasource.DbRole;
import com.oep.coremodel.datasource.ReadWriteRoutingDataSource;
import com.oep.coremodel.datasource.RoutingDataSourceConfig;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.system.OutboxEvent;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.event.*;
import com.oep.coremodel.exam.ActiveExamLock;
import com.oep.coremodel.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RoutingDataSourceAndDomainContractsQaTest {

    static class ExposedRoutingDataSource extends ReadWriteRoutingDataSource {
        Object currentKey() {
            return determineCurrentLookupKey();
        }
    }

    @Test
    void readWriteRoutingDataSourceSwitchesBetweenPrimaryAndReplica() {
        ExposedRoutingDataSource ds = new ExposedRoutingDataSource();
        try {
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            assertThat(ds.currentKey()).isEqualTo(DbRole.PRIMARY);

            TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
            assertThat(ds.currentKey()).isEqualTo(DbRole.REPLICA);
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        }

        RoutingDataSourceConfig cfg = new RoutingDataSourceConfig();
        assertThat(cfg.primaryDataSource()).isNotNull();
        assertThat(cfg.replicaDataSource()).isNotNull();
        DataSource primary = mock(DataSource.class);
        DataSource replica = mock(DataSource.class);
        DataSource routing = cfg.routingDataSource(primary, replica);
        assertThat(routing).isInstanceOf(ReadWriteRoutingDataSource.class);
        DataSource lazy = cfg.dataSource(routing);
        assertThat(lazy).isInstanceOf(LazyConnectionDataSourceProxy.class);
    }

    @Test
    void activeExamLockAndNotificationCategoryContracts() {
        UUID studentId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        Instant exp = Instant.parse("2026-12-07T10:00:00Z");

        assertThat(ActiveExamLock.key(studentId)).isEqualTo("active_exam:" + studentId);
        assertThat(ActiveExamLock.blocksAi(QuizType.MINI_QUIZ)).isFalse();
        assertThat(ActiveExamLock.blocksAi(QuizType.PRE_TEST)).isTrue();
        assertThat(ActiveExamLock.blocksAi(QuizType.POST_TEST)).isTrue();
        assertThat(ActiveExamLock.blocksAi(QuizType.MASS_EXAM)).isTrue();
        assertThat(ActiveExamLock.value(attemptId, QuizType.MASS_EXAM, exp))
                .contains("\"attempt_id\":\"" + attemptId + "\"")
                .contains("\"quiz_type\":\"MASS_EXAM\"")
                .contains("\"expires_at\":\"2026-12-07T10:00:00Z\"");

        assertThat(NotificationCategory.ALL).containsExactly(
                NotificationCategory.COURSE_UPDATES,
                NotificationCategory.GRADING,
                NotificationCategory.REMINDERS,
                NotificationCategory.MESSAGES);
        assertThat(NotificationCategory.of("QUIZ_GRADED")).isEqualTo(NotificationCategory.GRADING);
        assertThat(NotificationCategory.of("COURSE_ANNOUNCEMENT")).isEqualTo(NotificationCategory.COURSE_UPDATES);
        assertThat(NotificationCategory.of("QUIZ_DEADLINE_SOON")).isEqualTo(NotificationCategory.REMINDERS);
        assertThat(NotificationCategory.of("COURSE_MESSAGE")).isEqualTo(NotificationCategory.MESSAGES);
        assertThat(NotificationCategory.of("CERTIFICATE_ISSUED")).isNull();
    }

    @Test
    void outboxEventsFactoriesAndSerializationFailureHandling() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        Instant now = Instant.now();

        VideoTranscodeRequestedEvent vEvt = new VideoTranscodeRequestedEvent(id1, "raw/video.mp4", now);
        OutboxEvent oVideo = OutboxEvents.videoTranscode(vEvt, mapper);
        assertThat(oVideo.getAggregateType()).isEqualTo("LESSON_CONTENT");
        assertThat(oVideo.getAggregateId()).isEqualTo(id1);
        assertThat(oVideo.getEventType()).isEqualTo(MessagingConstants.RK_VIDEO_TRANSCODE);

        NotificationRequestedEvent nEvt = new NotificationRequestedEvent(
                id1, "QUIZ_GRADED", "Graded", "Score 90", "dedupe-1", "QUIZ", id2, now);
        OutboxEvent oNotif = OutboxEvents.notification(nEvt, mapper);
        assertThat(oNotif.getAggregateId()).isEqualTo(id1);
        assertThat(oNotif.getEventType()).isEqualTo(MessagingConstants.RK_NOTIFICATION);

        NotificationRequestedEvent anonNotif = new NotificationRequestedEvent(
                null, "SYS", "Sys", "Body", "dedupe-2", null, null, now);
        assertThat(OutboxEvents.notification(anonNotif, mapper).getAggregateId()).isNotNull();
        assertThat(OutboxEvents.email(anonNotif, mapper).getEventType()).isEqualTo(MessagingConstants.RK_EMAIL);

        AiIndexRequestedEvent aiEvt = new AiIndexRequestedEvent(UUID.randomUUID(), id1, id2, UUID.randomUUID(), 2, "UPSERT");
        OutboxEvent oAi = OutboxEvents.aiIndex(aiEvt, mapper);
        assertThat(oAi.getEventType()).isEqualTo(MessagingConstants.RK_AI_INDEX);

        ExamSubmissionQueuedEvent exEvt = new ExamSubmissionQueuedEvent(id1, id2, UUID.randomUUID(), now, now, false);
        OutboxEvent oExam = OutboxEvents.examSubmission(exEvt, mapper);
        assertThat(oExam.getEventType()).isEqualTo(MessagingConstants.RK_EXAM_SUBMISSION);

        ExamScoreSyncEvent syncEvt = new ExamScoreSyncEvent(id1, id2, UUID.randomUUID(), BigDecimal.TEN, now, now);
        QuizPublishedEvent pubEvt = new QuizPublishedEvent(id1, id2, "Final", now);
        assertThat(syncEvt.score()).isEqualTo(BigDecimal.TEN);
        assertThat(pubEvt.title()).isEqualTo("Final");

        ObjectMapper brokenMapper = mock(ObjectMapper.class);
        when(brokenMapper.writeValueAsString(any())).thenThrow(new JsonProcessingException("broken") {});
        assertThatThrownBy(() -> OutboxEvents.videoTranscode(vEvt, brokenMapper)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OutboxEvents.notification(nEvt, brokenMapper)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OutboxEvents.email(nEvt, brokenMapper)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OutboxEvents.aiIndex(aiEvt, brokenMapper)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OutboxEvents.examSubmission(exEvt, brokenMapper)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void baseEntityEqualityAndErrorCodes() {
        Quiz q1 = new Quiz();
        Quiz q2 = new Quiz();
        Course c1 = new Course();

        assertThat(q1).isEqualTo(q1);
        assertThat(q1).isNotEqualTo(null);
        assertThat(q1).isNotEqualTo(c1);
        assertThat(q1).isNotEqualTo(q2); // null IDs are never equal

        UUID shared = UUID.randomUUID();
        q1.setId(shared);
        q2.setId(shared);
        c1.setId(shared);
        assertThat(q1).isEqualTo(q2);
        assertThat(q1).isNotEqualTo(c1);
        assertThat(q1.hashCode()).isEqualTo(q2.hashCode());

        for (ErrorCode code : ErrorCode.values()) {
            assertThat(code.status()).isNotNull();
        }
    }
}
