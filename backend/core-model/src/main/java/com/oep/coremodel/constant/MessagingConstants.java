package com.oep.coremodel.constant;

public final class MessagingConstants {
    private MessagingConstants() {}

    public static final String EXCHANGE = "oep.events";

    /** v2: declared with a dead-letter exchange (a queue's arguments cannot be changed in place, hence the new name). */
    public static final String QUEUE_NOTIFICATION = "oep.worker.notification.v2";
    public static final String DLX = "oep.events.dlx";
    public static final String QUEUE_NOTIFICATION_DLQ = "oep.worker.notification.dlq";
    public static final String DLQ_ROUTING_KEY = "notification.dead";
    public static final String QUEUE_EMAIL = "oep.worker.email";
    public static final String QUEUE_EMAIL_DLQ = "oep.worker.email.dlq";
    public static final String DLQ_EMAIL_KEY = "email.dead";
    public static final String QUEUE_VIDEO = "oep.worker.video";
    public static final String QUEUE_VIDEO_DLQ = "oep.worker.video.dlq";
    public static final String DLQ_VIDEO_KEY = "video.dead";
    public static final String QUEUE_SCORE_SYNC = "oep.worker.score-sync";
    public static final String QUEUE_SCORE_SYNC_DLQ = "oep.worker.score-sync.dlq";
    public static final String DLQ_SCORE_SYNC_KEY = "score-sync.dead";
    public static final String QUEUE_AI_INDEX = "oep.ai-tutor.index";
    public static final String QUEUE_AI_INDEX_DLQ = "oep.ai-tutor.index.dlq";
    public static final String DLQ_AI_INDEX_KEY = "ai.index.dead";
    public static final String QUEUE_EXAM_SUBMISSION = "oep.worker.exam-submission";
    public static final String QUEUE_EXAM_SUBMISSION_DLQ = "oep.worker.exam-submission.dlq";
    public static final String DLQ_EXAM_SUBMISSION_KEY = "exam-submission.dead";

    public static final String RK_QUIZ_PUBLISHED = "quiz.published";
    public static final String RK_NOTIFICATION = "notification.requested";
    public static final String RK_EMAIL = "email.send";
    public static final String RK_VIDEO_TRANSCODE = "video.transcode";
    public static final String RK_AI_INDEX = "ai.index.requested";
    public static final String RK_SCORE_SYNC = "exam.score.sync";
    public static final String RK_EXAM_SUBMISSION = "exam.submission";
}
