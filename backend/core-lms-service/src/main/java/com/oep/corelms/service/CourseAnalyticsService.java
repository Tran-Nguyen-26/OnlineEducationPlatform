package com.oep.corelms.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.AiFinOpsSummary;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.CsatNpsSummary;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.DailyAiUsage;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.LearningGainBucket;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.LearningGainSummary;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.LessonDropOffItem;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.LoMasteryItem;
import com.oep.corelms.dto.admin.CourseAnalyticsResponse.SurveyCommentItem;
import com.oep.corelms.repository.CourseInstructorRepository;
import com.oep.corelms.repository.CourseRepository;
import com.oep.corelms.security.AiTutorAssertionIssuer;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Course-level pedagogical, satisfaction, and AI FinOps analytics for admins and assigned instructors. */
@Slf4j
@Service
public class CourseAnalyticsService {

    private final CourseRepository courses;
    private final CourseInstructorRepository courseInstructors;
    private final EntityManager em;
    private final ObjectMapper objectMapper;
    private final AiTutorAssertionIssuer assertionIssuer;
    private final RestClient aiTutorClient;

    @Autowired
    public CourseAnalyticsService(
            CourseRepository courses,
            CourseInstructorRepository courseInstructors,
            EntityManager em,
            ObjectMapper objectMapper,
            RestClient.Builder restClientBuilder,
            @Autowired(required = false) AiTutorAssertionIssuer assertionIssuer,
            @Value("${oep.ai-tutor.enabled:false}") boolean aiTutorEnabled,
            @Value("${oep.ai-tutor.base-url:}") String aiTutorBaseUrl) {
        this.courses = courses;
        this.courseInstructors = courseInstructors;
        this.em = em;
        this.objectMapper = objectMapper;
        this.assertionIssuer = assertionIssuer;
        this.aiTutorClient = buildAiTutorClient(restClientBuilder, aiTutorEnabled, aiTutorBaseUrl);
    }

    private static RestClient buildAiTutorClient(RestClient.Builder builder, boolean enabled, String baseUrl) {
        if (!enabled || baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1_500);
        factory.setReadTimeout(3_000);
        return builder.baseUrl(baseUrl.trim()).requestFactory(factory).build();
    }

    @Transactional(readOnly = true)
    public CourseAnalyticsResponse getCourseAnalytics(UUID courseId, UUID actorId, String role) {
        Course course = courses.findById(courseId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));
        if (!"ADMIN".equals(role)) {
            if (!"INSTRUCTOR".equals(role) || !courseInstructors.existsByCourse_IdAndInstructor_Id(courseId, actorId)) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "You are not assigned to this course");
            }
        }
        return new CourseAnalyticsResponse(
                course.getId(),
                course.getTitle(),
                computeLessonDropOff(courseId),
                computeLearningGain(courseId),
                computeLoMastery(courseId),
                computeCsatNps(courseId),
                computeAiFinOps(courseId));
    }

    @SuppressWarnings("unchecked")
    private List<LessonDropOffItem> computeLessonDropOff(UUID courseId) {
        long enrolledCount = ((Number) em.createNativeQuery("""
                        SELECT COUNT(*)
                        FROM enrollments
                        WHERE course_id = :courseId
                          AND status IN ('ACTIVE', 'COMPLETED', 'ARCHIVED_STATIC')
                        """)
                .setParameter("courseId", courseId)
                .getSingleResult()).longValue();

        List<Object[]> rows = em.createNativeQuery("""
                        SELECT l.id,
                               m.title AS module_title,
                               l.title AS lesson_title,
                               COUNT(DISTINCT CASE WHEN lp.status IN ('IN_PROGRESS', 'COMPLETED') OR lp.started_at IS NOT NULL THEN lp.enrollment_id END) AS started_count,
                               COUNT(DISTINCT CASE WHEN lp.status = 'COMPLETED' THEN lp.enrollment_id END) AS completed_count,
                               COALESCE(AVG(lp.watched_percent), 0.0) AS avg_watched
                        FROM lessons l
                        JOIN course_modules m ON m.id = l.module_id
                        LEFT JOIN lesson_progress lp ON lp.lesson_id = l.id
                          AND lp.enrollment_id IN (
                              SELECT e.id FROM enrollments e
                              WHERE e.course_id = :courseId
                                AND e.status IN ('ACTIVE', 'COMPLETED', 'ARCHIVED_STATIC')
                          )
                        WHERE m.course_id = :courseId
                        GROUP BY l.id, m.title, l.title, m."position", l."position"
                        ORDER BY m."position" ASC, l."position" ASC
                        """)
                .setParameter("courseId", courseId)
                .getResultList();

        List<LessonDropOffItem> items = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            UUID lessonId = toUuid(r[0]);
            String moduleTitle = (String) r[1];
            String lessonTitle = (String) r[2];
            long started = ((Number) r[3]).longValue();
            long completed = ((Number) r[4]).longValue();
            double avgWatched = round1(((Number) r[5]).doubleValue());
            double completionRate = enrolledCount == 0 ? 0.0 : round1(completed * 100.0 / enrolledCount);
            double dropOffRate = enrolledCount == 0 ? 0.0 : round1((enrolledCount - completed) * 100.0 / enrolledCount);
            items.add(new LessonDropOffItem(lessonId, moduleTitle, lessonTitle,
                    enrolledCount, started, completed, avgWatched, completionRate, dropOffRate));
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    private LearningGainSummary computeLearningGain(UUID courseId) {
        List<Object[]> rows = em.createNativeQuery("""
                        WITH quiz_max AS (
                            SELECT q.id AS quiz_id,
                                   q.quiz_type,
                                   COALESCE(SUM(qq.points), 0) AS max_points
                            FROM quizzes q
                            JOIN quiz_questions qq ON qq.quiz_id = q.id
                            WHERE q.course_id = :courseId
                              AND q.quiz_type IN ('PRE_TEST', 'POST_TEST', 'MASS_EXAM')
                            GROUP BY q.id, q.quiz_type
                            HAVING COALESCE(SUM(qq.points), 0) > 0
                        ),
                        attempt_pct AS (
                            SELECT qa.enrollment_id,
                                   qm.quiz_id,
                                   qm.quiz_type,
                                   (qr.final_score * 100.0 / qm.max_points) AS pct,
                                   qa.attempt_number
                            FROM quiz_attempts qa
                            JOIN quiz_max qm ON qm.quiz_id = qa.quiz_id
                            JOIN quiz_results qr ON qr.attempt_id = qa.id
                        ),
                        per_enrollment_quiz AS (
                            SELECT enrollment_id,
                                   quiz_type,
                                   MAX(pct) AS best_pct
                            FROM attempt_pct
                            GROUP BY enrollment_id, quiz_id, quiz_type
                        ),
                        paired AS (
                            SELECT enrollment_id,
                                   AVG(CASE WHEN quiz_type = 'PRE_TEST' THEN best_pct END) AS pre_pct,
                                   AVG(CASE WHEN quiz_type IN ('POST_TEST', 'MASS_EXAM') THEN best_pct END) AS post_pct
                            FROM per_enrollment_quiz
                            GROUP BY enrollment_id
                            HAVING COUNT(CASE WHEN quiz_type = 'PRE_TEST' THEN 1 END) > 0
                               AND COUNT(CASE WHEN quiz_type IN ('POST_TEST', 'MASS_EXAM') THEN 1 END) > 0
                        )
                        SELECT enrollment_id, pre_pct, post_pct
                        FROM paired
                        """)
                .setParameter("courseId", courseId)
                .getResultList();

        long declined = 0, lowGain = 0, midGain = 0, highGain = 0;
        double sumPre = 0.0, sumPost = 0.0;
        for (Object[] r : rows) {
            double pre = ((Number) r[1]).doubleValue();
            double post = ((Number) r[2]).doubleValue();
            double gain = post - pre;
            sumPre += pre;
            sumPost += post;
            if (gain < 0.0) {
                declined++;
            } else if (gain < 20.0) {
                lowGain++;
            } else if (gain < 40.0) {
                midGain++;
            } else {
                highGain++;
            }
        }

        long count = rows.size();
        double avgPre = count == 0 ? 0.0 : round1(sumPre / count);
        double avgPost = count == 0 ? 0.0 : round1(sumPost / count);
        double avgGain = count == 0 ? 0.0 : round1(avgPost - avgPre);
        double headroom = 100.0 - avgPre;
        double normalizedGain = (count == 0 || headroom <= 0.0) ? 0.0 : round2((avgPost - avgPre) / headroom);

        List<LearningGainBucket> distribution = List.of(
                new LearningGainBucket("< 0%", declined),
                new LearningGainBucket("0–19%", lowGain),
                new LearningGainBucket("20–39%", midGain),
                new LearningGainBucket(">= 40%", highGain));

        return new LearningGainSummary(count, avgPre, avgPost, avgGain, normalizedGain, distribution);
    }

    @SuppressWarnings("unchecked")
    private List<LoMasteryItem> computeLoMastery(UUID courseId) {
        List<Object[]> rows = em.createNativeQuery("""
                        SELECT lo.id,
                               lo.code,
                               lo.title,
                               lo.bloom_level,
                               COUNT(DISTINCT CASE WHEN qz.id IS NOT NULL THEN qq.question_id END) AS question_count,
                               COUNT(CASE WHEN qa.is_correct IS NOT NULL THEN 1 END) AS answer_count,
                               COUNT(CASE WHEN qa.is_correct = TRUE THEN 1 END) AS correct_count
                        FROM learning_outcomes lo
                        LEFT JOIN questions q ON q.learning_outcome_id = lo.id
                        LEFT JOIN quiz_questions qq ON qq.question_id = q.id
                        LEFT JOIN quizzes qz ON qz.id = qq.quiz_id AND qz.course_id = :courseId
                        LEFT JOIN quiz_attempts att ON att.quiz_id = qz.id
                        LEFT JOIN quiz_answers qa ON qa.attempt_id = att.id AND qa.question_id = q.id
                        WHERE lo.course_id = :courseId
                        GROUP BY lo.id, lo.code, lo.title, lo.bloom_level, lo."position"
                        ORDER BY lo."position" ASC, lo.code ASC
                        """)
                .setParameter("courseId", courseId)
                .getResultList();

        List<LoMasteryItem> items = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            UUID loId = toUuid(r[0]);
            String code = (String) r[1];
            String title = (String) r[2];
            String bloom = r[3] == null ? null : r[3].toString();
            long questionCount = ((Number) r[4]).longValue();
            long answerCount = ((Number) r[5]).longValue();
            long correctCount = ((Number) r[6]).longValue();
            double correctRate = answerCount == 0 ? 0.0 : round1(correctCount * 100.0 / answerCount);
            String masteryLevel = correctRate >= 80.0 ? "HIGH" : (correctRate >= 60.0 ? "MEDIUM" : "LOW");
            items.add(new LoMasteryItem(loId, code, title, bloom, questionCount, answerCount, correctRate, masteryLevel));
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    private CsatNpsSummary computeCsatNps(UUID courseId) {
        Object[] agg = (Object[]) em.createNativeQuery("""
                        SELECT COUNT(*),
                               COALESCE(AVG(csat_score), 0.0),
                               COUNT(CASE WHEN nps_score >= 9 THEN 1 END),
                               COUNT(CASE WHEN nps_score BETWEEN 7 AND 8 THEN 1 END),
                               COUNT(CASE WHEN nps_score <= 6 THEN 1 END)
                        FROM course_surveys
                        WHERE course_id = :courseId
                        """)
                .setParameter("courseId", courseId)
                .getSingleResult();

        long responseCount = ((Number) agg[0]).longValue();
        double avgCsat = responseCount == 0 ? 0.0 : round2(((Number) agg[1]).doubleValue());
        long promoters = ((Number) agg[2]).longValue();
        long passives = ((Number) agg[3]).longValue();
        long detractors = ((Number) agg[4]).longValue();
        double npsScore = responseCount == 0 ? 0.0 : round1((promoters - detractors) * 100.0 / responseCount);

        List<Object[]> commentRows = em.createNativeQuery("""
                        SELECT id, csat_score, nps_score, comment, submitted_at
                        FROM course_surveys
                        WHERE course_id = :courseId
                          AND comment IS NOT NULL
                          AND BTRIM(comment) <> ''
                        ORDER BY submitted_at DESC
                        LIMIT 10
                        """)
                .setParameter("courseId", courseId)
                .getResultList();

        List<SurveyCommentItem> comments = new ArrayList<>(commentRows.size());
        for (Object[] r : commentRows) {
            comments.add(new SurveyCommentItem(
                    toUuid(r[0]),
                    ((Number) r[1]).intValue(),
                    ((Number) r[2]).intValue(),
                    (String) r[3],
                    toInstant(r[4])));
        }
        return new CsatNpsSummary(responseCount, avgCsat, npsScore, promoters, passives, detractors, comments);
    }

    private AiFinOpsSummary computeAiFinOps(UUID courseId) {
        Object[] mistakeAgg = (Object[]) em.createNativeQuery("""
                        WITH avg_tok AS (
                            SELECT COALESCE(
                                AVG(CASE WHEN input_tokens IS NOT NULL OR output_tokens IS NOT NULL
                                    THEN COALESCE(input_tokens, 0) + COALESCE(output_tokens, 0) END),
                                0.0) AS avg_total
                            FROM ai_mistake_explanations
                            WHERE course_id = :courseId
                        )
                        SELECT COUNT(*),
                               COALESCE(SUM(hit_count), 0),
                               COALESCE(ROUND(SUM(hit_count) * COALESCE((SELECT avg_total FROM avg_tok), 0.0)), 0)
                        FROM ai_mistake_explanations
                        WHERE course_id = :courseId
                        """)
                .setParameter("courseId", courseId)
                .getSingleResult();

        long cacheEntries = ((Number) mistakeAgg[0]).longValue();
        long cacheHits = ((Number) mistakeAgg[1]).longValue();
        long savedTokens = ((Number) mistakeAgg[2]).longValue();

        RemoteAiFinOps remote = fetchRemoteAiFinOps(courseId);
        return new AiFinOpsSummary(
                remote.totalTurns,
                remote.answeredTurns,
                remote.abstainedTurns,
                remote.fallbackTurns,
                remote.inputTokens,
                remote.outputTokens,
                remote.estimatedCostUsd,
                remote.avgLatencyMs,
                remote.p95LatencyMs,
                cacheEntries,
                cacheHits,
                savedTokens,
                remote.daily);
    }

    private RemoteAiFinOps fetchRemoteAiFinOps(UUID courseId) {
        if (aiTutorClient == null || assertionIssuer == null) {
            return RemoteAiFinOps.ZERO;
        }
        try {
            UUID requestId = UUID.randomUUID();
            String assertion = assertionIssuer.issueIndexer(requestId);
            String body = aiTutorClient.get()
                    .uri("/internal/v1/ai/courses/{courseId}/finops", courseId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + assertion)
                    .header("X-Request-Id", requestId.toString())
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                return RemoteAiFinOps.ZERO;
            }
            JsonNode root = objectMapper.readTree(body);
            List<DailyAiUsage> daily = new ArrayList<>();
            JsonNode dailyNode = root.path("daily");
            if (dailyNode.isArray()) {
                for (JsonNode d : dailyNode) {
                    daily.add(new DailyAiUsage(
                            d.path("date").asText(""),
                            d.path("turns").asLong(0L),
                            d.path("inputTokens").asLong(0L),
                            d.path("outputTokens").asLong(0L),
                            d.path("estimatedCostUsd").asDouble(0.0)));
                }
            }
            return new RemoteAiFinOps(
                    root.path("totalTurns").asLong(0L),
                    root.path("answeredTurns").asLong(0L),
                    root.path("abstainedTurns").asLong(0L),
                    root.path("fallbackTurns").asLong(0L),
                    root.path("inputTokens").asLong(0L),
                    root.path("outputTokens").asLong(0L),
                    root.path("estimatedCostUsd").asDouble(0.0),
                    root.path("avgLatencyMs").asDouble(0.0),
                    root.path("p95LatencyMs").asDouble(0.0),
                    daily);
        } catch (Exception ex) {
            log.debug("AI Tutor finops unavailable for course {}; returning zero-fallback: {}", courseId, ex.getMessage());
            return RemoteAiFinOps.ZERO;
        }
    }

    private record RemoteAiFinOps(
            long totalTurns,
            long answeredTurns,
            long abstainedTurns,
            long fallbackTurns,
            long inputTokens,
            long outputTokens,
            double estimatedCostUsd,
            double avgLatencyMs,
            double p95LatencyMs,
            List<DailyAiUsage> daily) {
        static final RemoteAiFinOps ZERO = new RemoteAiFinOps(0, 0, 0, 0, 0, 0, 0.0, 0.0, 0.0, List.of());
    }

    private static UUID toUuid(Object value) {
        return value instanceof UUID u ? u : UUID.fromString(value.toString());
    }

    private static Instant toInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant i) return i;
        if (value instanceof OffsetDateTime odt) return odt.toInstant();
        if (value instanceof Timestamp ts) return ts.toInstant();
        return Instant.parse(value.toString());
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
