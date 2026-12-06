package dev.anubhav.ledgerline.api;

import dev.anubhav.ledgerline.api.Dtos.EntryView;
import dev.anubhav.ledgerline.api.Dtos.PostEntry;
import dev.anubhav.ledgerline.api.Dtos.PostingView;
import dev.anubhav.ledgerline.api.Dtos.Reverse;
import dev.anubhav.ledgerline.domain.EntryDraft;
import dev.anubhav.ledgerline.domain.Money;
import dev.anubhav.ledgerline.domain.PostingLine;
import dev.anubhav.ledgerline.domain.PostingResult;
import dev.anubhav.ledgerline.security.CurrentTenant;
import dev.anubhav.ledgerline.service.EntryQueryService;
import dev.anubhav.ledgerline.service.PostingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Currency;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The journal API. There is deliberately no PUT, PATCH or DELETE: posted entries are history.
 * A mistake is corrected with POST /entries/{id}/reversal, which posts a new, linked entry.
 * test/api/ImmutableApiIT asserts that no mutating mapping exists on any controller.
 */
@RestController
@RequestMapping("/entries")
public class EntryController {
    private final PostingService postings;
    private final EntryQueryService queries;

    public EntryController(PostingService postings, EntryQueryService queries) {
        this.postings = postings;
        this.queries = queries;
    }

    @PostMapping
    public ResponseEntity<EntryView> post(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
            @Valid @RequestBody PostEntry req) {
        UUID tenant = CurrentTenant.of(jwt);
        var draft = new EntryDraft(
                req.description(),
                req.effectiveDate(),
                req.lines().stream()
                        .map(l -> new PostingLine(
                                l.accountId(), l.side(), Money.of(l.amount(), Currency.getInstance(l.currency()))))
                        .toList());
        return respond(tenant, postings.post(tenant, key, draft));
    }

    @PostMapping("/{id}/reversal")
    public ResponseEntity<EntryView> reverse(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 255) String key,
            @Valid @RequestBody Reverse req) {
        UUID tenant = CurrentTenant.of(jwt);
        return respond(tenant, postings.reverse(tenant, id, key, req.effectiveDate()));
    }

    @GetMapping("/{id}")
    public EntryView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return view(CurrentTenant.of(jwt), id);
    }

    /** Pattern matching over the sealed result: 201 for a new entry, 200 for a replay. */
    private ResponseEntity<EntryView> respond(UUID tenant, PostingResult result) {
        EntryView body = view(tenant, result.entryId());
        return switch (result) {
            case PostingResult.Posted p ->
                ResponseEntity.created(URI.create("/entries/" + p.entryId())).body(body);
            case PostingResult.Replayed r ->
                ResponseEntity.status(HttpStatus.OK)
                        .header("Idempotent-Replayed", "true")
                        .body(body);
        };
    }

    private EntryView view(UUID tenant, UUID id) {
        var v = queries.get(tenant, id);
        return new EntryView(
                v.entry().id(),
                v.entry().description(),
                v.entry().effectiveDate(),
                v.entry().postedAt(),
                v.entry().reversesEntryId(),
                v.postings().stream()
                        .map(p -> new PostingView(
                                p.accountId(), Dtos.decimal(p.amountMinor(), p.currency()), p.currency()))
                        .toList());
    }
}
