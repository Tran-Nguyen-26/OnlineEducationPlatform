package com.oep.coremodel.qa;

import com.oep.coremodel.exception.BusinessException;
import com.oep.coremodel.exception.ErrorCode;
import com.oep.coremodel.util.CsvSanitizer;
import com.oep.coremodel.web.ApiExceptionHandler;
import com.oep.coremodel.web.CorrelationMdcFilter;
import com.oep.coremodel.web.PageResponse;
import jakarta.servlet.FilterChain;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApiExceptionHandlerAndWebQaTest {

    static class TestApiExceptionHandler extends ApiExceptionHandler {}

    @SuppressWarnings("unused")
    void dummyEndpoint(String arg) {}

    private final TestApiExceptionHandler handler = new TestApiExceptionHandler();

    @Test
    void handleBusinessFormatsProblemDetailWithAndWithoutDetails() {
        BusinessException simple = new BusinessException(ErrorCode.QUIZ_LOCKED, "Quiz is locked");
        ResponseEntity<ProblemDetail> r1 = handler.handleBusiness(simple);
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(r1.getBody()).isNotNull();
        assertThat(r1.getBody().getTitle()).isEqualTo("QUIZ_LOCKED");
        assertThat(r1.getBody().getType().toString()).isEqualTo("https://oep.local/problems/quiz-locked");
        assertThat(r1.getBody().getProperties()).containsEntry("code", "QUIZ_LOCKED");
        assertThat(r1.getBody().getProperties()).doesNotContainKey("details");

        BusinessException detailed = new BusinessException(
                ErrorCode.RETAKE_COOLDOWN_ACTIVE, "Cooldown active", Map.of("retryAfterSeconds", 3600));
        ResponseEntity<ProblemDetail> r2 = handler.handleBusiness(detailed);
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(r2.getBody().getProperties()).containsEntry("details", Map.of("retryAfterSeconds", 3600));
    }

    @Test
    void handleValidationAndConstraintViolations() throws Exception {
        Method m = getClass().getDeclaredMethod("dummyEndpoint", String.class);
        MethodParameter mp = new MethodParameter(m, 0);

        BeanPropertyBindingResult br = new BeanPropertyBindingResult(new Object(), "req");
        br.addError(new FieldError("req", "title", "must not be blank"));
        br.addError(new ObjectError("req", "global rule failed"));
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(mp, br);

        ResponseEntity<ProblemDetail> resp = handler.handleValidation(ex);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody().getDetail()).contains("title: must not be blank").contains("req: global rule failed");

        BeanPropertyBindingResult emptyBr = new BeanPropertyBindingResult(new Object(), "req");
        ResponseEntity<ProblemDetail> emptyResp = handler.handleValidation(new MethodArgumentNotValidException(mp, emptyBr));
        assertThat(emptyResp.getBody().getDetail()).isEqualTo("Dữ liệu không hợp lệ");

        @SuppressWarnings("unchecked")
        ConstraintViolation<Object> cv = mock(ConstraintViolation.class);
        Path path = mock(Path.class);
        when(path.toString()).thenReturn("page");
        when(cv.getPropertyPath()).thenReturn(path);
        when(cv.getMessage()).thenReturn("must be >= 0");

        ResponseEntity<ProblemDetail> cvResp = handler.handleConstraintViolation(
                new ConstraintViolationException(Set.of(cv)));
        assertThat(cvResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(cvResp.getBody().getDetail()).contains("page: must be >= 0");

        ResponseEntity<ProblemDetail> emptyCvResp = handler.handleConstraintViolation(
                new ConstraintViolationException(Collections.emptySet()));
        assertThat(emptyCvResp.getBody().getDetail()).isEqualTo("Dữ liệu không hợp lệ");
    }

    @Test
    void handleBadRequestMaxUploadDataIntegrityAndOptimisticLock() {
        ResponseEntity<ProblemDetail> badReq = handler.handleBadRequest(
                new MissingServletRequestParameterException("courseId", "UUID"));
        assertThat(badReq.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badReq.getBody().getTitle()).isEqualTo("BAD_REQUEST");

        ResponseEntity<ProblemDetail> upload = handler.handleMaxUploadSize(new MaxUploadSizeExceededException(1024));
        assertThat(upload.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(upload.getBody().getTitle()).isEqualTo("PAYLOAD_TOO_LARGE");

        ResponseEntity<ProblemDetail> dup = handler.handleDataIntegrity(
                new DataIntegrityViolationException("dup", new SQLException("unique", "23505")));
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(dup.getBody().getTitle()).isEqualTo("DUPLICATE_RESOURCE");

        ResponseEntity<ProblemDetail> tooLong = handler.handleDataIntegrity(
                new DataIntegrityViolationException("trunc", new SQLException("too long", "22001")));
        assertThat(tooLong.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(tooLong.getBody().getTitle()).isEqualTo("VALUE_TOO_LONG");

        ResponseEntity<ProblemDetail> fk = handler.handleDataIntegrity(
                new DataIntegrityViolationException("fk", new SQLException("fk", "23503")));
        assertThat(fk.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(fk.getBody().getTitle()).isEqualTo("DATA_INTEGRITY_VIOLATION");

        ResponseEntity<ProblemDetail> nonSql = handler.handleDataIntegrity(
                new DataIntegrityViolationException("generic"));
        assertThat(nonSql.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(nonSql.getBody().getTitle()).isEqualTo("DATA_INTEGRITY_VIOLATION");

        ResponseEntity<ProblemDetail> stale = handler.handleOptimisticLock(
                new ObjectOptimisticLockingFailureException("QuizAttempt", "id-1"));
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(stale.getBody().getTitle()).isEqualTo("STALE_VERSION");
    }

    @Test
    void correlationMdcFilterPropagatesGeneratesAndCleansUpMdc() throws Exception {
        CorrelationMdcFilter filter = new CorrelationMdcFilter();

        // 1. Existing trimmed header + principal
        MockHttpServletRequest req1 = new MockHttpServletRequest();
        req1.addHeader(CorrelationMdcFilter.HEADER, "  corr-abc-123  ");
        req1.setUserPrincipal(() -> "student-42");
        MockHttpServletResponse res1 = new MockHttpServletResponse();

        AtomicReference<String> seenReqId = new AtomicReference<>();
        AtomicReference<String> seenUserId = new AtomicReference<>();
        FilterChain chain1 = (rq, rs) -> {
            seenReqId.set(MDC.get("requestId"));
            seenUserId.set(MDC.get("userId"));
        };
        filter.doFilter(req1, res1, chain1);
        assertThat(seenReqId.get()).isEqualTo("corr-abc-123");
        assertThat(seenUserId.get()).isEqualTo("student-42");
        assertThat(res1.getHeader(CorrelationMdcFilter.HEADER)).isEqualTo("corr-abc-123");
        assertThat(MDC.get("requestId")).isNull();
        assertThat(MDC.get("userId")).isNull();

        // 2. Oversized header (>128 chars) + blank principal + exception cleanup
        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.addHeader(CorrelationMdcFilter.HEADER, "x".repeat(130));
        req2.setUserPrincipal(() -> "   ");
        MockHttpServletResponse res2 = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(req2, res2, (rq, rs) -> {
            assertThat(MDC.get("requestId")).hasSize(36);
            assertThat(MDC.get("userId")).isNull();
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void pageResponseAndCsvSanitizerWorkAsExpected() {
        var page = new PageImpl<>(List.of(10, 20), PageRequest.of(1, 2), 5);
        PageResponse<String> pr = PageResponse.of(page, i -> "item-" + i);
        assertThat(pr.items()).containsExactly("item-10", "item-20");
        assertThat(pr.total()).isEqualTo(5L);
        assertThat(pr.page()).isEqualTo(1);
        assertThat(pr.size()).isEqualTo(2);
        assertThat(pr.totalPages()).isEqualTo(3);

        assertThat(CsvSanitizer.escape(null)).isEmpty();
        assertThat(CsvSanitizer.escape("")).isEmpty();
        assertThat(CsvSanitizer.escape("Normal")).isEqualTo("Normal");
        assertThat(CsvSanitizer.escape("=SUM(A1:A2)")).isEqualTo("'=SUM(A1:A2)");
        assertThat(CsvSanitizer.escape("+cmd")).isEqualTo("'+cmd");
        assertThat(CsvSanitizer.escape("-10")).isEqualTo("'-10");
        assertThat(CsvSanitizer.escape("@admin")).isEqualTo("'@admin");
        assertThat(CsvSanitizer.escape("\tTabbed")).isEqualTo("'\tTabbed");
        assertThat(CsvSanitizer.escape("\rCarriage")).isEqualTo("\"'\rCarriage\"");
        assertThat(CsvSanitizer.escape("a, \"b\"\nc")).isEqualTo("\"a, \"\"b\"\"\nc\"");
    }
}
