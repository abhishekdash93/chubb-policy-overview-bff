package com.chubb.apac.policy.api;

import com.chubb.apac.policy.api.mapper.InvalidRequestException;
import com.chubb.apac.policy.domain.exception.DuplicatePolicyIdsException;
import com.chubb.apac.policy.domain.exception.InvalidSearchCriteriaException;
import com.chubb.apac.policy.domain.exception.PolicyNotFoundException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.lang.Nullable;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into an RFC 7807 {@link ProblemDetail} (D7) with the request's
 * {@code correlationId}, plus {@code errors[{field, message}]} for validation failures (contract
 * schema {@code Problem}). Spring's own MVC exceptions (404 no route, 405, 415, …) go through
 * {@link #handleExceptionInternal}, so they get the correlation ID too. Nothing internal (stack
 * traces, SQL, raw input) is ever returned.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    /** Response header set by the correlation-ID filter; part of the API contract. */
    static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    static final String VALIDATION_FAILED = "Request validation failed.";

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // ---- domain and API exceptions ---------------------------------------------------------

    @ExceptionHandler(PolicyNotFoundException.class)
    ResponseEntity<Object> handleNotFound(PolicyNotFoundException ex, WebRequest request) {
        return problem(HttpStatus.NOT_FOUND, ex.getMessage(), request);
    }

    @ExceptionHandler(DuplicatePolicyIdsException.class)
    ResponseEntity<Object> handleDuplicates(DuplicatePolicyIdsException ex, WebRequest request) {
        String ids = ex.getDuplicates().stream().map(UUID::toString).sorted().collect(Collectors.joining(", "));
        return problem(HttpStatus.BAD_REQUEST, "policyIds contains duplicates: " + ids, request);
    }

    @ExceptionHandler({InvalidSearchCriteriaException.class, InvalidRequestException.class})
    ResponseEntity<Object> handleBadRequest(RuntimeException ex, WebRequest request) {
        return problem(HttpStatus.BAD_REQUEST, ex.getMessage(), request);
    }

    /** Query/path parameter constraints from the contract (the generated interface is {@code @Validated}). */
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<Object> handleConstraintViolation(ConstraintViolationException ex, WebRequest request) {
        List<Map<String, String>> errors = ex.getConstraintViolations().stream()
                .map(v -> fieldError(lastNode(v), v.getMessage()))
                .toList();
        return validationProblem(errors, request);
    }

    /** Last resort: log everything, return nothing internal. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        log.error("Unhandled exception", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred. Quote the correlationId when reporting it.", request);
    }

    // ---- Spring MVC exceptions with clearer client messages --------------------------------

    /** Request body bean validation (e.g. policyIds size). */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> fieldError(e.getField(), e.getDefaultMessage()))
                .toList();
        return validationProblem(errors, request);
    }

    /** Spring's built-in method validation, used if the controller is not proxied for validation. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> fieldError(result.getMethodParameter().getParameterName(),
                                error.getDefaultMessage())))
                .toList();
        return validationProblem(errors, request);
    }

    /** A parameter that can't be converted: bad UUID, unknown enum value, malformed date. */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String name = ex.getPropertyName();
        Class<?> type = ex.getRequiredType();
        if (ex instanceof MethodArgumentTypeMismatchException m) {
            name = m.getName();
            if (type != null && Collection.class.isAssignableFrom(type)) {
                // e.g. ?status=FOO for List<PolicyStatus>: describe the element type
                type = ResolvableType.forMethodParameter(m.getParameter()).asCollection().resolveGeneric(0);
            }
        }
        return problem(HttpStatus.BAD_REQUEST, "Parameter '%s' %s.".formatted(name, expectation(type)), request);
    }

    /** Missing body, malformed JSON or a value of the wrong type. Jackson's message is not echoed. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return problem(HttpStatus.BAD_REQUEST,
                "Request body is missing or is not valid JSON for this operation.", request);
    }

    /** Every problem built by the base class (404 no route, 405, 415, …) gets the correlation ID. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        if (body == null && ex instanceof ErrorResponse errorResponse) {
            // Spring's own exceptions arrive without a body; their ProblemDetail lives on the exception.
            body = errorResponse.getBody();
        }
        if (body instanceof ProblemDetail problem) {
            problem.setProperty("correlationId", correlationId(request));
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request);
    }

    // ---- helpers ---------------------------------------------------------------------------

    private ResponseEntity<Object> validationProblem(List<Map<String, String>> errors, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, VALIDATION_FAILED);
        problem.setProperty("correlationId", correlationId(request));
        problem.setProperty("errors", errors.stream()
                .sorted(Comparator.comparing((Map<String, String> e) -> e.get("field"))
                        .thenComparing(e -> e.get("message")))
                .toList());
        return ResponseEntity.badRequest().body(problem);
    }

    private ResponseEntity<Object> problem(HttpStatus status, String detail, WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("correlationId", correlationId(request));
        return ResponseEntity.status(status).body(problem);
    }

    private static Map<String, String> fieldError(String field, String message) {
        return Map.of("field", field == null ? "" : field, "message", message == null ? "is invalid" : message);
    }

    private static String lastNode(ConstraintViolation<?> violation) {
        String name = null;
        for (Path.Node node : violation.getPropertyPath()) {
            name = node.getName();
        }
        return name;
    }

    private static String expectation(@Nullable Class<?> type) {
        if (type == null) {
            return "has an invalid value";
        }
        if (type == UUID.class) {
            return "must be a UUID";
        }
        if (type == LocalDate.class) {
            return "must be a date in the format YYYY-MM-DD";
        }
        if (type.isEnum()) {
            return "must be one of " + Arrays.stream(type.getEnumConstants()).map(Object::toString)
                    .collect(Collectors.joining(", "));
        }
        if (Number.class.isAssignableFrom(type)) {
            return "must be a number";
        }
        if (type == Boolean.class) {
            return "must be true or false";
        }
        return "has an invalid value";
    }

    private static String correlationId(WebRequest request) {
        if (request instanceof ServletWebRequest servlet && servlet.getResponse() != null) {
            return servlet.getResponse().getHeader(CORRELATION_ID_HEADER);
        }
        return null;
    }
}
