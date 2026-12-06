package dev.anubhav.ledgerline.api;

import dev.anubhav.ledgerline.domain.LedgerException;
import dev.anubhav.ledgerline.domain.UnbalancedEntryException;
import dev.anubhav.ledgerline.service.PostingService;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error is an RFC 9457 problem document (the successor of RFC 7807): a JSON body with
 * type, title, status and detail. Extending ResponseEntityExceptionHandler gives the same
 * shape to Spring's own errors (validation failures, missing headers, bad JSON).
 */
@RestControllerAdvice
public class ProblemHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(LedgerException.class)
    ResponseEntity<ProblemDetail> ledger(LedgerException e) {
        // Exhaustive switch over a sealed hierarchy: a new LedgerException subtype that is not
        // handled here is a compile error, not a silent 500.
        HttpStatus status =
                switch (e) {
                    case LedgerException.NotFound n -> HttpStatus.NOT_FOUND;
                    case LedgerException.AlreadyReversed a -> HttpStatus.CONFLICT;
                    case LedgerException.PeriodClosed p -> HttpStatus.CONFLICT;
                    case LedgerException.IdempotencyConflict c -> HttpStatus.UNPROCESSABLE_CONTENT;
                    case LedgerException.InsufficientFunds f -> HttpStatus.UNPROCESSABLE_CONTENT;
                    case LedgerException.CurrencyMismatch m -> HttpStatus.UNPROCESSABLE_CONTENT;
                    case UnbalancedEntryException u -> HttpStatus.UNPROCESSABLE_CONTENT;
                };
        return problem(status, e.getClass().getSimpleName(), e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ProblemDetail> badRequest(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "BadRequest", e.getMessage());
    }

    @ExceptionHandler(PostingService.ContentionException.class)
    ResponseEntity<ProblemDetail> contention(PostingService.ContentionException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Retry-After", "1")
                .body(body(HttpStatus.SERVICE_UNAVAILABLE, "Contention", e.getMessage()));
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String type, String detail) {
        return ResponseEntity.status(status).body(body(status, type, detail));
    }

    private static ProblemDetail body(HttpStatus status, String type, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create(
                "https://github.com/itsanubhav009/ledgerline/blob/main/docs/errors.md#" + type.toLowerCase()));
        pd.setTitle(type);
        return pd;
    }
}
