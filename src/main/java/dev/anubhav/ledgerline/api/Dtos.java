package dev.anubhav.ledgerline.api;

import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.domain.Side;
import dev.anubhav.ledgerline.persistence.AccountEntity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/**
 * Request and response bodies. Bean Validation annotations are checked by Spring before the
 * controller runs ({@code @Valid}); failures become 400 problem responses listing each field.
 * Amounts travel as decimal strings in JSON, never as floating-point numbers.
 */
public final class Dtos {
    private Dtos() {}

    public record CreateAccount(
            @NotBlank @Size(max = 50) String code,
            @NotBlank @Size(max = 200) String name,
            @NotNull AccountType type,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            boolean allowNegative) {}

    public record AccountView(
            UUID id,
            String code,
            String name,
            AccountType type,
            String currency,
            boolean allowNegative,
            String balance,
            String naturalBalance,
            long version) {

        static AccountView of(AccountEntity a) {
            return new AccountView(
                    a.id(),
                    a.code(),
                    a.name(),
                    a.type(),
                    a.currency(),
                    a.allowNegative(),
                    decimal(a.balanceMinor(), a.currency()),
                    decimal(a.type().naturalBalance(a.balanceMinor()), a.currency()),
                    a.version());
        }
    }

    public record Line(
            @NotNull UUID accountId,
            @NotNull Side side,
            @NotNull @Positive BigDecimal amount,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) {}

    public record PostEntry(
            @NotBlank @Size(max = 500) String description,
            @NotNull LocalDate effectiveDate,
            @NotNull @Size(min = 2, max = 100) List<@Valid @NotNull Line> lines) {}

    public record Reverse(@NotNull LocalDate effectiveDate) {}

    public record PostingView(UUID accountId, String amount, String currency) {}

    public record EntryView(
            UUID id,
            String description,
            LocalDate effectiveDate,
            Instant postedAt,
            UUID reversesEntryId,
            List<PostingView> postings) {}

    static String decimal(long minor, String currency) {
        return BigDecimal.valueOf(minor, Currency.getInstance(currency).getDefaultFractionDigits())
                .toPlainString();
    }
}
