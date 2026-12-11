package com.oep.coremodel.web;

import com.oep.coremodel.exception.BusinessException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.net.URI;
import java.sql.SQLException;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * RFC 7807 error bodies ({@code application/problem+json}) shared by every servlet service. Besides the standard
 * {@code type/title/status/detail} members each response keeps the legacy {@code code} and {@code message} fields the
 * frontend already reads, so the format is richer without breaking any client.
 * Services extend this class and add {@code @RestControllerAdvice}.
 */
public abstract class ApiExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ProblemDetail> handleBusiness(BusinessException ex) {
        return problem(ex.getCode().status(), ex.getCode().name(), ex.getMessage(), ex.getDetails());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex) {
        String message = Stream.concat(
                        ex.getBindingResult().getFieldErrors().stream()
                                .map(f -> f.getField() + ": " + f.getDefaultMessage()),
                        ex.getBindingResult().getGlobalErrors().stream()
                                .map(g -> g.getObjectName() + ": " + g.getDefaultMessage()))
                .collect(Collectors.joining("; "));
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message.isBlank() ? "Dữ liệu không hợp lệ" : message);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(ConstraintViolationException ex) {
        String message = ex.getConstraintViolations().stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .collect(Collectors.joining("; "));
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message.isBlank() ? "Dữ liệu không hợp lệ" : message);
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class,
            MissingRequestHeaderException.class,
            MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetail> handleBadRequest(Exception ex) {
        return problem(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Yêu cầu không hợp lệ");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetail> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Kích thước tệp vượt quá giới hạn cho phép");
    }

    /** Safety net for unique, truncation, and FK constraint violations. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> handleDataIntegrity(DataIntegrityViolationException ex) {
        Throwable cause = ex.getMostSpecificCause();
        if (cause instanceof SQLException sqlEx) {
            String state = sqlEx.getSQLState();
            if ("23505".equals(state)) {
                return problem(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE", "Dữ liệu đã tồn tại hoặc bị trùng lặp");
            }
            if ("22001".equals(state)) {
                return problem(HttpStatus.BAD_REQUEST, "VALUE_TOO_LONG", "Dữ liệu vượt quá độ dài cho phép");
            }
        }
        return problem(HttpStatus.CONFLICT, "DATA_INTEGRITY_VIOLATION", "Bản ghi này vẫn đang được tham chiếu nên không thể thay đổi/xóa");
    }

    /** Two writers raced on the same @Version row: the loser gets a clear 409 instead of silently overwriting. */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleOptimisticLock(ObjectOptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, "STALE_VERSION", "Dữ liệu vừa được người khác cập nhật. Hãy tải lại rồi thử lại.");
    }

    protected static ResponseEntity<ProblemDetail> problem(HttpStatusCode status, String code, String message) {
        return problem(status, code, message, null);
    }

    protected static ResponseEntity<ProblemDetail> problem(HttpStatusCode status, String code, String message, Map<String, Object> details) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, message);
        pd.setType(URI.create("https://oep.local/problems/" + code.toLowerCase().replace('_', '-')));
        pd.setTitle(code);
        pd.setProperty("code", code);
        pd.setProperty("message", message);
        if (details != null) {
            pd.setProperty("details", details);
        }
        return ResponseEntity.status(status).body(pd);
    }
}
