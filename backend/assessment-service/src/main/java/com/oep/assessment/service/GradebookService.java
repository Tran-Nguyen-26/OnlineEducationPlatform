package com.oep.assessment.service;

import com.oep.assessment.dto.GradeRubricScoreItem;
import com.oep.assessment.dto.GradebookResponse;
import com.oep.assessment.dto.PendingGradingResponse;
import com.oep.assessment.dto.QuizAnalyticsResponse;
import com.oep.assessment.repository.AssignmentGradeRubricScoreRepository;
import com.oep.assessment.repository.QuizAnswerRepository;
import com.oep.coremodel.entity.quiz.QuizAnswer;
import java.time.Duration;
import com.oep.assessment.repository.AssignmentGradeRepository;
import com.oep.assessment.repository.AssignmentRepository;
import com.oep.assessment.repository.AssignmentSubmissionRepository;
import com.oep.assessment.repository.CourseInstructorRepository;
import com.oep.assessment.repository.EnrollmentRepository;
import com.oep.assessment.repository.QuizAttemptRepository;
import com.oep.assessment.repository.QuizQuestionRepository;
import com.oep.assessment.repository.QuizRepository;
import com.oep.assessment.repository.QuizResultRepository;
import com.oep.assessment.repository.UserProfileRepository;
import com.oep.coremodel.entity.assignment.Assignment;
import com.oep.coremodel.entity.assignment.AssignmentGrade;
import com.oep.coremodel.entity.assignment.AssignmentSubmission;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.course.CourseInstructor;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.identity.UserProfile;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.entity.quiz.QuizQuestion;
import com.oep.coremodel.entity.quiz.QuizResult;
import com.oep.coremodel.enums.AssignmentStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.oep.assessment.repository.CompletionWaiverRepository;
import com.oep.assessment.repository.CourseRepository;
import com.oep.coremodel.entity.enrollment.CompletionWaiver;
import com.oep.coremodel.grading.FinalGrade;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Course gradebook (quizzes + assignments × students) and the cross-course "needs grading" queue, for assigned instructors and admins. */
@Service
@RequiredArgsConstructor
public class GradebookService {

    private static final Set<EnrollmentStatus> GRADED_ROSTER = EnumSet.of(
            EnrollmentStatus.ACTIVE,
            EnrollmentStatus.COMPLETED,
            EnrollmentStatus.ARCHIVED_STATIC);

    private final QuizRepository quizzes;
    private final QuizQuestionRepository quizQuestions;
    private final QuizAttemptRepository attempts;
    private final QuizResultRepository quizResults;
    private final QuizAnswerRepository quizAnswers;
    private final CompletionWaiverRepository waivers;
    private final CourseRepository courses;
    private final AssignmentRepository assignments;
    private final AssignmentSubmissionRepository submissions;
    private final AssignmentGradeRepository grades;
    private final AssignmentGradeRubricScoreRepository gradeRubricScores;
    private final EnrollmentRepository enrollments;
    private final CourseInstructorRepository courseInstructors;
    private final UserProfileRepository userProfiles;

    @Transactional(readOnly = true)
    public GradebookResponse gradebook(UUID courseId, UUID userId, String role) {
        requireAccess(courseId, userId, role);
        List<Quiz> courseQuizzes = quizzes.findByCourse_IdOrderByCreatedAtDesc(courseId);
        List<Assignment> courseAssignments = assignments.findByCourse_IdOrderByCreatedAtDesc(courseId);

        List<GradebookResponse.Column> columns = new ArrayList<>();
        Map<UUID, BigDecimal> maxByColumn = new LinkedHashMap<>();
        for (Quiz q : courseQuizzes) {
            BigDecimal max = quizQuestions.findByQuiz_IdOrderByPositionAsc(q.getId()).stream()
                    .map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);
            columns.add(new GradebookResponse.Column(q.getId(), "QUIZ", q.getTitle(), max, q.getDeadline()));
            maxByColumn.put(q.getId(), max);
        }
        for (Assignment a : courseAssignments) {
            columns.add(new GradebookResponse.Column(a.getId(), "ASSIGNMENT", a.getTitle(), a.getMaxScore(), a.getDeadline()));
            maxByColumn.put(a.getId(), a.getMaxScore());
        }

        Course course = courses.findById(courseId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Course not found"));

        List<GradebookResponse.Row> rows = new ArrayList<>();
        for (Enrollment e : enrollments.findByCourse_IdAndStatusIn(courseId, GRADED_ROSTER)) {
            Map<UUID, GradebookResponse.Cell> cells = new LinkedHashMap<>();
            Set<UUID> waived = waivers.findByEnrollment_Id(e.getId()).stream().map(CompletionWaiver::getTargetId).collect(Collectors.toSet());
            List<Double> quizPercents = new ArrayList<>();
            List<Double> assignmentPercents = new ArrayList<>();
            List<FinalGrade.WeightedItem> weightedItems = new ArrayList<>();
            boolean pending = false;

            for (Quiz q : courseQuizzes) {
                if (q.isLocked()) continue;
                List<QuizAttempt> mine = attempts.findByQuiz_IdAndEnrollment_IdOrderByAttemptNumberAsc(q.getId(), e.getId());
                BigDecimal best = bestScore(q, mine);
                boolean isWaived = waived.contains(q.getId());
                // Skip pending checks on waived items so waived ungraded/queued attempts never block passing.
                boolean attemptPending = !isWaived && mine.stream().anyMatch(this::isAttemptPending);
                boolean hasInProgress = mine.stream().anyMatch(a -> a.getStatus() == QuizAttemptStatus.IN_PROGRESS);
                String status = mine.isEmpty() ? "NONE"
                        : attemptPending ? "SUBMITTED"
                        : best != null ? "GRADED"
                        : hasInProgress ? "IN_PROGRESS" : "SUBMITTED";
                cells.put(q.getId(), new GradebookResponse.Cell(best, mine.size(), status));
                // Exclude PRE_TEST and MINI_QUIZ from official final grade calculation.
                if (q.isOfficialGraded() && !isWaived) {
                    if (attemptPending) pending = true;
                    double pct = percentOf(best, maxByColumn.get(q.getId()));
                    quizPercents.add(pct);
                    if (q.getWeightPercent() != null && q.getWeightPercent().compareTo(BigDecimal.ZERO) > 0) {
                        weightedItems.add(new FinalGrade.WeightedItem(pct, q.getWeightPercent()));
                    }
                }
            }
            for (Assignment a : courseAssignments) {
                AssignmentSubmission sub = submissions.findByAssignment_IdAndEnrollment_Id(a.getId(), e.getId()).orElse(null);
                BigDecimal score = null;
                boolean isWaived = waived.contains(a.getId());
                if (sub == null) {
                    cells.put(a.getId(), new GradebookResponse.Cell(null, 0, "NONE"));
                } else {
                    score = grades.findBySubmission_Id(sub.getId()).map(AssignmentGrade::getScore).orElse(null);
                    boolean waitingRegrade = sub.getStatus() == AssignmentStatus.PENDING_REGRADE
                            || sub.getStatus() == AssignmentStatus.CLAIMED;
                    cells.put(a.getId(), new GradebookResponse.Cell(score, sub.getSubmissionCount(),
                            (score == null || waitingRegrade) ? "SUBMITTED" : "GRADED"));
                    if (!isWaived && (score == null || waitingRegrade)) pending = true;
                }
                if (!isWaived) {
                    double pct = percentOf(score, a.getMaxScore());
                    assignmentPercents.add(pct);
                    if (a.getWeightPercent() != null && a.getWeightPercent().compareTo(BigDecimal.ZERO) > 0) {
                        weightedItems.add(new FinalGrade.WeightedItem(pct, a.getWeightPercent()));
                    }
                }
            }

            FinalGrade.Result fg = FinalGrade.computeWeighted(weightedItems, quizPercents, assignmentPercents, course.getQuizWeightPercent());
            Boolean passed = course.getPassingPercent() == null ? null
                    : (!pending && (fg.finalPercent() == null || fg.finalPercent() >= course.getPassingPercent()));

            User student = e.getStudent();
            String name = userProfiles.findById(student.getId()).map(UserProfile::getFullName).orElse(student.getEmail());
            BigDecimal avg = fg.finalPercent() == null ? null : BigDecimal.valueOf(fg.finalPercent());
            rows.add(new GradebookResponse.Row(e.getId(), student.getId(), name, student.getEmail(), e.getStatus().name(), cells, avg,
                    fg.quizPercent(), fg.assignmentPercent(), fg.finalPercent(), passed, pending));
        }
        rows.sort(Comparator.comparing(GradebookResponse.Row::studentName, String.CASE_INSENSITIVE_ORDER));
        return new GradebookResponse(courseId, course.getTitle(), course.getQuizWeightPercent(), course.getPassingPercent(), columns, rows);
    }

    private static double percentOf(BigDecimal score, BigDecimal max) {
        if (score == null || max == null || max.signum() <= 0) return 0.0;
        return score.doubleValue() * 100.0 / max.doubleValue();
    }

    /** Submissions still waiting for a first grade or a regrade; instructors see only their courses, admins see all. */
    @Transactional(readOnly = true)
    public List<PendingGradingResponse> pendingGrading(UUID userId, String role) {
        Set<AssignmentStatus> waiting = EnumSet.of(
                AssignmentStatus.SUBMITTED,
                AssignmentStatus.CLAIMED,
                AssignmentStatus.PENDING_REGRADE);
        List<AssignmentSubmission> found;
        if ("ADMIN".equals(role)) {
            found = submissions.findByStatusInOrderBySubmittedAtAsc(waiting);
        } else {
            List<UUID> courseIds = courseInstructors.findByInstructor_Id(userId).stream()
                    .map(CourseInstructor::getCourse).map(Course::getId).toList();
            if (courseIds.isEmpty()) {
                return List.of();
            }
            found = submissions.findByAssignment_Course_IdInAndStatusInOrderBySubmittedAtAsc(courseIds, waiting);
        }
        java.time.Instant now = java.time.Instant.now();
        return found.stream().map(s -> {
            User student = s.getEnrollment().getStudent();
            String name = userProfiles.findById(student.getId()).map(UserProfile::getFullName).orElse(student.getEmail());
            Assignment a = s.getAssignment();
            var masked = BlindGradingHelper.mask(a.isBlindGrading(), role, s.getId(), name, student.getEmail());
            var grade = grades.findBySubmission_Id(s.getId());
            List<GradeRubricScoreItem> rubricScores = grade
                    .map(g -> gradeRubricScores.findByGrade_IdOrderByPositionAsc(g.getId()).stream()
                            .map(GradeRubricScoreItem::from)
                            .toList())
                    .orElse(List.of());
            boolean claimActive = s.isClaimActive(now) && s.getClaimedBy() != null;
            UUID claimedBy = claimActive ? s.getClaimedBy().getId() : null;
            String claimedByName = claimActive
                    ? userProfiles.findById(claimedBy).map(UserProfile::getFullName).orElse(s.getClaimedBy().getEmail())
                    : null;
            String effectiveStatus = (s.getStatus() == AssignmentStatus.CLAIMED && !claimActive)
                    ? (grade.isPresent() ? AssignmentStatus.PENDING_REGRADE.name() : AssignmentStatus.SUBMITTED.name())
                    : s.getStatus().name();
            return new PendingGradingResponse(
                    s.getId(),
                    a.getId(),
                    a.getTitle(),
                    a.getCourse().getId(),
                    a.getCourse().getTitle(),
                    masked.displayName(),
                    masked.email(),
                    effectiveStatus,
                    s.isLate(),
                    s.getSubmittedAt(),
                    masked.anonymous(),
                    claimedBy,
                    claimedByName,
                    claimActive ? s.getClaimedAt() : null,
                    claimActive ? s.getClaimExpiresAt() : null,
                    rubricScores);
        }).toList();
    }

    private void addPercent(List<BigDecimal> percents, BigDecimal score, BigDecimal max) {
        if (score != null && max != null && max.signum() > 0) {
            percents.add(score.multiply(BigDecimal.valueOf(100)).divide(max, 1, RoundingMode.HALF_UP));
        }
    }

    private boolean isAttemptPending(QuizAttempt a) {
        if (a.getStatus() == QuizAttemptStatus.QUEUED) {
            return true;
        }
        if ((a.getStatus() == QuizAttemptStatus.SUBMITTED || a.getStatus() == QuizAttemptStatus.AUTO_FINALIZED)
                && quizResults.findByAttempt_Id(a.getId()).isEmpty()) {
            return true;
        }
        return quizAnswers.hasPendingEssay(a.getId());
    }

    private BigDecimal bestScore(Quiz quiz, List<QuizAttempt> mine) {
        List<BigDecimal> scores = mine.stream()
                .map(a -> quizResults.findByAttempt_Id(a.getId()).map(QuizResult::getFinalScore).orElse(null))
                .filter(Objects::nonNull).toList();
        if (scores.isEmpty()) {
            return null;
        }
        return switch (quiz.getGradingPolicy()) {
            case HIGHEST -> scores.stream().max(Comparator.naturalOrder()).orElse(null);
            case LATEST -> scores.get(scores.size() - 1);
            case AVERAGE -> scores.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(scores.size()), 2, RoundingMode.HALF_UP);
        };
    }

    @Transactional(readOnly = true)
    public QuizAnalyticsResponse quizAnalytics(UUID courseId, UUID quizId, UUID userId, String role) {
        requireAccess(courseId, userId, role);
        Quiz quiz = quizzes.findById(quizId)
                .filter(q -> q.getCourse().getId().equals(courseId))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Quiz not found in this course"));
        List<QuizQuestion> qs = quizQuestions.findByQuiz_IdOrderByPositionAsc(quizId);
        BigDecimal max = qs.stream().map(QuizQuestion::getPoints).reduce(BigDecimal.ZERO, BigDecimal::add);

        List<QuizAttempt> all = attempts.findByQuiz_IdOrderByStartedAtDesc(quizId);
        Map<UUID, UserProfile> profiles = new java.util.HashMap<>();
        List<QuizAnalyticsResponse.AttemptRow> rows = new ArrayList<>();
        Map<UUID, int[]> stats = new LinkedHashMap<>();
        qs.forEach(x -> stats.put(x.getQuestion().getId(), new int[2]));
        BigDecimal sum = BigDecimal.ZERO;
        int scored = 0;
        for (QuizAttempt a : all) {
            User student = a.getEnrollment().getStudent();
            UserProfile prof = profiles.computeIfAbsent(student.getId(), id -> userProfiles.findById(id).orElse(null));
            QuizResult r = quizResults.findByAttempt_Id(a.getId()).orElse(null);
            Long dur = a.getSubmittedAt() == null ? null : Duration.between(a.getStartedAt(), a.getSubmittedAt()).getSeconds();
            rows.add(new QuizAnalyticsResponse.AttemptRow(a.getId(), student.getId(),
                    prof != null ? prof.getFullName() : student.getEmail(), student.getEmail(), a.getAttemptNumber(),
                    a.getStatus().name(), a.getStartedAt(), a.getSubmittedAt(), dur,
                    r != null ? r.getAutoScore() : null, r != null ? r.getFinalScore() : null,
                    r != null ? r.getAdjustmentReason() : null));
            if (r != null && a.getStatus() != com.oep.coremodel.enums.QuizAttemptStatus.IN_PROGRESS) {
                sum = sum.add(r.getFinalScore());
                scored++;
                for (QuizAnswer ans : quizAnswers.findByAttempt_Id(a.getId())) {
                    if (ans.getCorrect() == null) continue; // skip ungraded essays
                    int[] st = stats.get(ans.getQuestion().getId());
                    if (st != null) {
                        st[0]++;
                        if (Boolean.TRUE.equals(ans.getCorrect())) st[1]++;
                    }
                }
            }
        }
        List<QuizAnalyticsResponse.QuestionStat> qStats = qs.stream().map(x -> {
            int[] st = stats.get(x.getQuestion().getId());
            return new QuizAnalyticsResponse.QuestionStat(x.getQuestion().getId(), x.getPosition(), x.getQuestion().getQuestionText(),
                    x.getQuestion().getQuestionType().name(), x.getPoints(), st[0], st[1]);
        }).toList();
        long students = all.stream().map(a -> a.getEnrollment().getStudent().getId()).distinct().count();
        BigDecimal avg = scored == 0 ? null : sum.divide(BigDecimal.valueOf(scored), 2, RoundingMode.HALF_UP);
        return new QuizAnalyticsResponse(quizId, quiz.getTitle(), max, quiz.getMaxAttempts(), all.size(), (int) students, avg, rows, qStats);
    }

    private void requireAccess(UUID courseId, UUID userId, String role) {
        if ("ADMIN".equals(role)) {
            return;
        }
        if (!"INSTRUCTOR".equals(role) || !courseInstructors.existsByCourse_IdAndInstructor_Id(courseId, userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "You are not assigned to this course");
        }
    }
}
