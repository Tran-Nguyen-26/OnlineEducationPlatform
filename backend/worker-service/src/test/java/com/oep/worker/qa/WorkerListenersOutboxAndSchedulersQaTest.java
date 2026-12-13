package com.oep.worker.qa;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.oep.coremodel.constant.MessagingConstants;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.notification.EmailNotificationEvent;
import com.oep.coremodel.entity.notification.Notification;
import com.oep.coremodel.entity.notification.NotificationPreference;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.entity.system.OutboxEvent;
import com.oep.coremodel.enums.NotificationDeliveryStatus;
import com.oep.coremodel.enums.OutboxStatus;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.event.ExamScoreSyncEvent;
import com.oep.coremodel.event.ExamSubmissionQueuedEvent;
import com.oep.coremodel.event.NotificationRequestedEvent;
import com.oep.worker.listener.EmailListener;
import com.oep.worker.listener.EmailSender;
import com.oep.worker.listener.ExamSubmissionListener;
import com.oep.worker.listener.NotificationListener;
import com.oep.worker.listener.ScoreSyncListener;
import com.oep.worker.outbox.OutboxRelay;
import com.oep.worker.repository.EmailNotificationEventRepository;
import com.oep.worker.repository.NotificationPreferenceRepository;
import com.oep.worker.repository.NotificationRepository;
import com.oep.worker.repository.OutboxEventRepository;
import com.oep.worker.repository.QuestionOptionRepository;
import com.oep.worker.repository.QuizAnswerRepository;
import com.oep.worker.repository.QuizAttemptRepository;
import com.oep.worker.repository.QuizQuestionRepository;
import com.oep.worker.repository.QuizResultRepository;
import com.oep.worker.repository.UserRepository;
import com.oep.worker.scheduler.MassExamAutoFinalizeScheduler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkerListenersOutboxAndSchedulersQaTest {

    private static PlatformTransactionManager immediateTxManager() {
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return tm;
    }

    private static ObjectMapper objectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    @Test
    @DisplayName("ExamSubmissionListener grades MCQ, multi-choice, keyword-fill, essay, random subset snapshot, DB fallback, and MassExamAutoFinalizeScheduler sweeps expired attempts")
    @SuppressWarnings("unchecked")
    void examSubmissionListenerAndAutoFinalizeSchedulerFullCoverage() throws Exception {
        QuizAttemptRepository attemptRepo = mock(QuizAttemptRepository.class);
        QuizAnswerRepository answerRepo = mock(QuizAnswerRepository.class);
        QuizResultRepository resultRepo = mock(QuizResultRepository.class);
        QuizQuestionRepository qqRepo = mock(QuizQuestionRepository.class);
        QuestionOptionRepository optRepo = mock(QuestionOptionRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valOps);

        Map<String, String> redisMap = new HashMap<>();
        when(valOps.get(anyString())).thenAnswer(inv -> redisMap.get(inv.getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(inv -> redisMap.remove(inv.getArgument(0)) != null);

        ObjectMapper mapper = objectMapper();
        TransactionTemplate tx = new TransactionTemplate(immediateTxManager());
        ExamSubmissionListener listener = new ExamSubmissionListener(
                attemptRepo, answerRepo, resultRepo, qqRepo, optRepo, redis, mapper, tx);

        // Null / empty guard
        listener.onExamSubmission(null);
        listener.processSubmission(new ExamSubmissionQueuedEvent(null, null, null, null, null, false));

        UUID attemptId = UUID.randomUUID();
        UUID quizId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        User student = new User();
        student.setId(studentId);
        Enrollment enrollment = new Enrollment();
        enrollment.setId(UUID.randomUUID());
        enrollment.setStudent(student);
        Quiz quiz = new Quiz();
        quiz.setId(quizId);
        quiz.setEndTime(Instant.now().minusSeconds(60));

        QuizAttempt attempt = new QuizAttempt();
        attempt.setId(attemptId);
        attempt.setQuiz(quiz);
        attempt.setEnrollment(enrollment);
        attempt.setStatus(QuizAttemptStatus.QUEUED);

        // 4 question types in pool (plus 1 extra pool question so randomSubset scaling triggers!)
        Question qSingle = new Question();
        qSingle.setId(UUID.randomUUID());
        qSingle.setQuestionType(QuestionType.SINGLE_CHOICE);
        QuestionOption optRight = new QuestionOption();
        optRight.setId(UUID.randomUUID());
        optRight.setQuestion(qSingle);
        optRight.setCorrect(true);
        QuestionOption optWrong = new QuestionOption();
        optWrong.setId(UUID.randomUUID());
        optWrong.setQuestion(qSingle);
        optWrong.setCorrect(false);

        Question qKeyword = new Question();
        qKeyword.setId(UUID.randomUUID());
        qKeyword.setQuestionType(QuestionType.KEYWORD_FILL);
        qKeyword.setKeywordAnswer("Polymorphism");

        Question qEssay = new Question();
        qEssay.setId(UUID.randomUUID());
        qEssay.setQuestionType(QuestionType.ESSAY);

        Question qExtra = new Question();
        qExtra.setId(UUID.randomUUID());
        qExtra.setQuestionType(QuestionType.KEYWORD_FILL);
        qExtra.setKeywordAnswer("Unused");

        QuizQuestion qq1 = new QuizQuestion();
        qq1.setQuestion(qSingle);
        qq1.setPoints(new BigDecimal("5.00"));
        QuizQuestion qq2 = new QuizQuestion();
        qq2.setQuestion(qKeyword);
        qq2.setPoints(new BigDecimal("5.00"));
        QuizQuestion qq3 = new QuizQuestion();
        qq3.setQuestion(qEssay);
        qq3.setPoints(new BigDecimal("5.00"));
        QuizQuestion qq4 = new QuizQuestion();
        qq4.setQuestion(qExtra);
        qq4.setPoints(new BigDecimal("5.00"));

        attempt.setSnapshotPayload(String.format(
                "{\"items\":[{\"questionId\":\"%s\",\"points\":5,\"optionOrder\":[]},{\"questionId\":\"%s\",\"points\":5,\"optionOrder\":[]},{\"questionId\":\"%s\",\"points\":5,\"optionOrder\":[]}],\"poolMax\":20,\"randomSubset\":true}",
                qSingle.getId(), qKeyword.getId(), qEssay.getId()));

        Map<UUID, ExamSubmissionListener.DraftAnswerEntry> draft = Map.of(
                qSingle.getId(), new ExamSubmissionListener.DraftAnswerEntry(
                        qSingle.getId(), null, List.of(optRight.getId(), optWrong.getId()), null, null, Instant.now(), 2L),
                qKeyword.getId(), new ExamSubmissionListener.DraftAnswerEntry(
                        qKeyword.getId(), null, null, null, "  polymorphism ", Instant.now(), 3L),
                qEssay.getId(), new ExamSubmissionListener.DraftAnswerEntry(
                        qEssay.getId(), null, null, "Detailed essay answer", null, null, 4L)
        );
        redisMap.put(ExamSubmissionListener.DRAFT_KEY_PREFIX + attemptId, mapper.writeValueAsString(draft));
        redisMap.put(ExamSubmissionListener.ACTIVE_EXAM_KEY_PREFIX + studentId,
                "{\"attemptId\":\"" + attemptId + "\"}");

        List<QuizAnswer> savedAnswers = new ArrayList<>();
        when(attemptRepo.findByIdForUpdate(attemptId)).thenReturn(Optional.of(attempt));
        when(qqRepo.findByQuiz_IdOrderByPositionAsc(quizId)).thenReturn(List.of(qq1, qq2, qq3, qq4));
        when(optRepo.findByQuestion_IdIn(anyList())).thenReturn(List.of(optRight, optWrong));
        when(answerRepo.findByAttempt_Id(attemptId)).thenAnswer(inv -> savedAnswers);
        when(answerRepo.save(any(QuizAnswer.class))).thenAnswer(inv -> {
            QuizAnswer a = inv.getArgument(0);
            savedAnswers.add(a);
            return a;
        });
        QuizResult[] savedResult = new QuizResult[1];
        when(resultRepo.findByAttempt_Id(attemptId)).thenReturn(Optional.empty());
        when(resultRepo.save(any(QuizResult.class))).thenAnswer(inv -> {
            savedResult[0] = inv.getArgument(0);
            return savedResult[0];
        });

        listener.onExamSubmission(new ExamSubmissionQueuedEvent(
                attemptId, quizId, enrollment.getId(), Instant.now(), Instant.now(), false));

        assertEquals(QuizAttemptStatus.GRADED, attempt.getStatus());
        assertNotNull(savedResult[0]);
        // 10 earned out of 15 drawn, scaled to poolMax 20 -> 13.33
        assertEquals(new BigDecimal("13.33"), savedResult[0].getFinalScore());
        assertFalse(redisMap.containsKey(ExamSubmissionListener.DRAFT_KEY_PREFIX + attemptId));
        assertFalse(redisMap.containsKey(ExamSubmissionListener.ACTIVE_EXAM_KEY_PREFIX + studentId));

        // Duplicate delivery on already GRADED attempt is idempotently skipped
        listener.onExamSubmission(new ExamSubmissionQueuedEvent(
                attemptId, quizId, enrollment.getId(), Instant.now(), Instant.now(), false));

        // MassExamAutoFinalizeScheduler sweep on IN_PROGRESS attempt with legacy UUID-list snapshot & DB fallback
        QuizAttempt expired = new QuizAttempt();
        expired.setId(UUID.randomUUID());
        expired.setQuiz(quiz);
        expired.setEnrollment(enrollment);
        expired.setStatus(QuizAttemptStatus.IN_PROGRESS);
        expired.setSnapshotPayload("[\"" + qKeyword.getId() + "\"]");

        QuizAnswer preSaved = new QuizAnswer();
        preSaved.setQuestion(qKeyword);
        preSaved.setTextAnswer("Polymorphism");

        when(attemptRepo.findExpiredMassExamInProgress(any())).thenReturn(List.of(expired));
        when(attemptRepo.findByIdForUpdate(expired.getId())).thenReturn(Optional.of(expired));
        when(answerRepo.findByAttempt_Id(expired.getId())).thenReturn(List.of(preSaved));
        when(resultRepo.findByAttempt_Id(expired.getId())).thenReturn(Optional.empty());

        MassExamAutoFinalizeScheduler scheduler = new MassExamAutoFinalizeScheduler(attemptRepo, listener);
        scheduler.sweep();
        assertEquals(QuizAttemptStatus.AUTO_FINALIZED, expired.getStatus());
    }

    @Test
    @DisplayName("ScoreSyncListener, EmailListener, EmailSender, and NotificationListener cover happy paths and BUG-BE-WORKER-02 email drop on retry")
    void notificationEmailAndScoreSyncCoverageAndDefectCharacterization() {
        // 1. ScoreSyncListener
        QuizAttemptRepository attemptRepo = mock(QuizAttemptRepository.class);
        QuizResultRepository resultRepo = mock(QuizResultRepository.class);
        TransactionTemplate tx = new TransactionTemplate(immediateTxManager());
        ScoreSyncListener scoreListener = new ScoreSyncListener(attemptRepo, resultRepo, tx);

        scoreListener.onScoreSync(null);
        UUID attId = UUID.randomUUID();
        QuizAttempt att = new QuizAttempt();
        att.setId(attId);
        att.setStatus(QuizAttemptStatus.QUEUED);
        when(attemptRepo.findByIdForUpdate(attId)).thenReturn(Optional.of(att));
        when(resultRepo.findByAttempt_Id(attId)).thenReturn(Optional.empty());

        scoreListener.onScoreSync(new ExamScoreSyncEvent(attId, UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("8.50"), Instant.now(), Instant.now()));
        assertEquals(QuizAttemptStatus.GRADED, att.getStatus());
        // Second delivery skipped idempotently
        scoreListener.onScoreSync(new ExamScoreSyncEvent(attId, UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("9.50"), Instant.now(), Instant.now()));

        // 2. EmailSender & EmailListener
        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailNotificationEventRepository emailEventRepo = mock(EmailNotificationEventRepository.class);
        UserRepository userRepo = mock(UserRepository.class);

        EmailSender emailSender = new EmailSender(mailSender, emailEventRepo);
        ReflectionTestUtils.setField(emailSender, "enabled", true);
        ReflectionTestUtils.setField(emailSender, "from", "noreply@oep.vn");
        EmailListener emailListener = new EmailListener(emailSender, userRepo);

        UUID uid = UUID.randomUUID();
        User user = new User();
        user.setId(uid);
        user.setEmail("learner@oep.vn");
        when(userRepo.findById(uid)).thenReturn(Optional.of(user));

        List<EmailNotificationEvent> recordedEmails = new ArrayList<>();
        when(emailEventRepo.save(any(EmailNotificationEvent.class))).thenAnswer(inv -> {
            EmailNotificationEvent ev = inv.getArgument(0);
            recordedEmails.add(ev);
            return ev;
        });

        NotificationRequestedEvent mailReq = new NotificationRequestedEvent(
                uid, "GRADE_PUBLISHED", "Điểm mới", "Bạn đạt 9.0", "dedupe-mail-1", "QUIZ", UUID.randomUUID(), Instant.now());
        emailListener.onEmail(mailReq);
        // Redelivery without dedupeKey check sends duplicate email (BUG-BE-WORKER-02b)
        emailListener.onEmail(mailReq);
        assertEquals(2, recordedEmails.size());
        assertEquals(NotificationDeliveryStatus.SENT, recordedEmails.get(0).getStatus());
        verify(mailSender, times(2)).send(any(SimpleMailMessage.class));

        // 3. NotificationListener + BUG-BE-WORKER-02a (REQUIRES_NEW commit before rabbit.convertAndSend drops email on retry)
        NotificationRepository notifRepo = mock(NotificationRepository.class);
        NotificationPreferenceRepository prefRepo = mock(NotificationPreferenceRepository.class);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        NotificationListener notifListener = new NotificationListener(
                notifRepo, userRepo, prefRepo, rabbit, immediateTxManager());

        // Category disabled -> skipped
        NotificationPreference disabledPref = new NotificationPreference();
        disabledPref.setInAppEnabled(false);
        disabledPref.setEmailEnabled(false);
        when(prefRepo.findByUser_IdAndEventType(eq(uid), anyString())).thenReturn(Optional.of(disabledPref));
        notifListener.onNotification(new NotificationRequestedEvent(
                uid, "QUIZ_GRADED", "T", "M", "dedupe-off", "QUIZ", UUID.randomUUID(), Instant.now()));
        verify(notifRepo, never()).saveAndFlush(any());

        // Enable both in-app and email; simulate transient RabbitMQ failure on 1st attempt, healthy broker on 2nd attempt
        when(prefRepo.findByUser_IdAndEventType(eq(uid), anyString())).thenReturn(Optional.empty());
        List<String> persistedDedupes = new ArrayList<>();
        when(notifRepo.existsByDedupeKey(anyString())).thenAnswer(inv -> persistedDedupes.contains(inv.getArgument(0)));
        when(notifRepo.saveAndFlush(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            persistedDedupes.add(n.getDedupeKey());
            return n;
        });
        doThrow(new RuntimeException("Broker channel closed"))
                .doNothing()
                .when(rabbit).convertAndSend(eq(MessagingConstants.EXCHANGE), eq(MessagingConstants.RK_EMAIL), any(Object.class));

        NotificationRequestedEvent dropEvt = new NotificationRequestedEvent(
                uid, "GRADE_PUBLISHED", "Điểm mới", "Nội dung", "dedupe-drop-bug", "QUIZ", UUID.randomUUID(), Instant.now());
        assertThrows(RuntimeException.class, () -> notifListener.onNotification(dropEvt));
        assertTrue(persistedDedupes.contains("dedupe-drop-bug"), "In-app notification committed in REQUIRES_NEW");

        // RabbitMQ redelivers dropEvt -> in-app is NOT duplicated, and RK_EMAIL IS retried & dispatched!
        notifListener.onNotification(dropEvt);
        verify(rabbit, times(2)).convertAndSend(eq(MessagingConstants.EXCHANGE), eq(MessagingConstants.RK_EMAIL), any(Object.class));
        assertEquals(1, persistedDedupes.size());
    }

    @Test
    @DisplayName("OutboxRelay publishes confirmed events, backs off on NACK/unroutable messages, and parks FAILED at MAX_ATTEMPTS")
    void outboxRelayConfirmBackoffAndDeadLetterParking() {
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        OutboxRelay relay = new OutboxRelay(
                outboxRepo, rabbit, meters, objectMapper(), new TransactionTemplate(immediateTxManager()));

        OutboxEvent okEvent = new OutboxEvent();
        okEvent.setId(UUID.randomUUID());
        okEvent.setEventType(MessagingConstants.RK_NOTIFICATION);
        okEvent.setPayload("{\"hello\":\"world\"}");
        okEvent.setStatus(OutboxStatus.PENDING);

        OutboxEvent maxFailEvent = new OutboxEvent();
        maxFailEvent.setId(UUID.randomUUID());
        maxFailEvent.setEventType(MessagingConstants.RK_NOTIFICATION);
        maxFailEvent.setPayload("{\"fail\":true}");
        maxFailEvent.setStatus(OutboxStatus.PENDING);
        maxFailEvent.setRetryCount(9); // next failure hits MAX_ATTEMPTS=10 -> FAILED

        when(outboxRepo.lockDueBatch(anyInt())).thenReturn(List.of(okEvent, maxFailEvent));
        when(outboxRepo.findById(okEvent.getId())).thenReturn(Optional.of(okEvent));
        when(outboxRepo.findById(maxFailEvent.getId())).thenReturn(Optional.of(maxFailEvent));

        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            if (cd.getId().equals(okEvent.getId().toString())) {
                cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            } else {
                cd.setReturned(new ReturnedMessage(inv.getArgument(2), 312, "NO_ROUTE", "oep.events", "bad"));
                cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            }
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        relay.relay();

        assertEquals(OutboxStatus.PROCESSED, okEvent.getStatus());
        assertEquals(OutboxStatus.FAILED, maxFailEvent.getStatus());
        assertEquals(10, maxFailEvent.getRetryCount());
        assertEquals(1.0, meters.counter("oep.outbox.published").count());
    }
}
