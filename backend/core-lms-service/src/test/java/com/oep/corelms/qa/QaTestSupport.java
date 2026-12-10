package com.oep.corelms.qa;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.oep.coremodel.entity.course.Course;
import com.oep.coremodel.entity.enrollment.Enrollment;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.entity.quiz.Question;
import com.oep.coremodel.entity.quiz.QuestionBank;
import com.oep.coremodel.entity.quiz.QuestionOption;
import com.oep.coremodel.entity.quiz.Quiz;
import com.oep.coremodel.entity.quiz.QuizAttempt;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.EnrollmentStatus;
import com.oep.coremodel.enums.QuizAttemptStatus;
import com.oep.coremodel.enums.QuizType;
import com.oep.coremodel.enums.UserRole;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Shared unit-test helpers for {@code com.oep.corelms.qa}.
 */
final class QaTestSupport {

    private QaTestSupport() {
    }

    static PlatformTransactionManager noOpTxManager() {
        return new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
            }
        };
    }

    /** Matches Spring Boot's default Jackson2ObjectMapperBuilder configuration. */
    static ObjectMapper springDefaultObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return mapper;
    }

    static User user(UUID id, String email, UserRole role, AccountStatus status) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setRole(role);
        u.setAccountStatus(status);
        return u;
    }

    static Course course(UUID id, String code, String title, CourseLifecycleStatus status) {
        com.oep.coremodel.entity.course.Subject subject = new com.oep.coremodel.entity.course.Subject();
        subject.setId(UUID.randomUUID());
        subject.setName(code + " Subject");

        Course c = new Course();
        c.setId(id);
        c.setSubject(subject);
        c.setTitle(title);
        c.setLifecycleStatus(status);
        return c;
    }

    static Enrollment enrollment(UUID id, Course course, User student, EnrollmentStatus status) {
        Enrollment e = new Enrollment();
        e.setId(id);
        e.setCourse(course);
        e.setStudent(student);
        e.setStatus(status);
        e.setEnrolledAt(Instant.now().minusSeconds(3600));
        return e;
    }

    static Quiz quiz(UUID id, Course course, QuizType type, Integer timeLimitSec, int maxAttempts) {
        Quiz q = new Quiz();
        q.setId(id);
        q.setCourse(course);
        q.setTitle(type.name() + " Quiz");
        q.setQuizType(type);
        q.setTimeLimitSeconds(timeLimitSec);
        q.setMaxAttempts(maxAttempts);
        return q;
    }

    static Question questionInCourseBank(UUID id, Course course, String text) {
        QuestionBank bank = new QuestionBank();
        bank.setId(UUID.randomUUID());
        bank.setCourse(course);
        bank.setName("Main Bank");

        Question q = new Question();
        q.setId(id);
        q.setQuestionBank(bank);
        q.setQuestionText(text);
        return q;
    }

    static QuestionOption option(UUID id, Question question, String text, boolean correct, int position) {
        QuestionOption o = new QuestionOption();
        o.setId(id);
        o.setQuestion(question);
        o.setOptionText(text);
        o.setCorrect(correct);
        o.setPosition(position);
        return o;
    }

    static QuizAttempt attempt(UUID id, Quiz quiz, Enrollment enrollment, QuizAttemptStatus status, Instant startedAt) {
        QuizAttempt a = new QuizAttempt();
        a.setId(id);
        a.setQuiz(quiz);
        a.setEnrollment(enrollment);
        a.setStatus(status);
        a.setStartedAt(startedAt);
        a.setAttemptNumber(1);
        return a;
    }
}
