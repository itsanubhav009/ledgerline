package dev.anubhav.ledgerline.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Executable;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyTest {

    @Test
    void decimalAdditionIsExactWhereDoubleIsNot() {
        assertThat(0.10 + 0.20).isNotEqualTo(0.30); // the bug Money exists to prevent
        assertThat(Money.of("0.10", "INR").plus(Money.of("0.20", "INR"))).isEqualTo(Money.of("0.30", "INR"));
    }

    @Test
    void thereIsNoWayToBuildMoneyFromABinaryFloatingPointNumber() {
        Stream<Executable> all =
                Stream.concat(Arrays.stream(Money.class.getConstructors()), Arrays.stream(Money.class.getMethods()));
        assertThat(all.filter(e -> Arrays.stream(e.getParameterTypes())
                        .anyMatch(t -> t == double.class || t == float.class || t == Double.class || t == Float.class)))
                .as("constructors or methods taking double/float")
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"1.005,INR", "0.001,USD", "1.5,JPY"})
    void rejectsMoreDecimalPlacesThanTheCurrencyHasInsteadOfRounding(String amount, String currency) {
        assertThatThrownBy(() -> Money.of(amount, currency)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void usesTheCurrencysOwnScale() {
        assertThat(Money.of("12.34", "INR").minor()).isEqualTo(1234);
        assertThat(Money.of("1234", "JPY").minor()).isEqualTo(1234); // yen has no minor unit
        assertThat(Money.of("1.234", "BHD").minor()).isEqualTo(1234); // dinar has three
    }

    @Test
    void refusesToMixCurrenciesOrOverflow() {
        assertThatThrownBy(() -> Money.of("1", "INR").plus(Money.of("1", "USD")))
                .isInstanceOf(IllegalArgumentException.class);
        Money max = new Money(Long.MAX_VALUE, java.util.Currency.getInstance("INR"));
        assertThatThrownBy(() -> max.plus(Money.of("0.01", "INR"))).isInstanceOf(ArithmeticException.class);
    }
}
