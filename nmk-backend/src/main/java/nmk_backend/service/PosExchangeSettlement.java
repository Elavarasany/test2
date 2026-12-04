package nmk_backend.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Pure settlement calculation for an exchange. This class does not record
 * payments or mutate inventory; the transactional exchange service owns those
 * side effects after all validation has succeeded.
 */
public final class PosExchangeSettlement {

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private PosExchangeSettlement() {
    }

    public static Result calculate(BigDecimal returnedValue, BigDecimal replacementValue) {
        return calculate(returnedValue, replacementValue, returnedValue);
    }

    /**
     * Limits exchange credit and refunds to the amount actually collected from
     * the original sale and not already refunded. Gross returned value remains
     * available for sales-reversal reporting.
     */
    public static Result calculate(
            BigDecimal returnedValue,
            BigDecimal replacementValue,
            BigDecimal refundablePaidAmount
    ) {
        BigDecimal returned = normalize(returnedValue, "Returned value");
        BigDecimal replacement = normalize(replacementValue, "Replacement value");
        BigDecimal refundable = normalize(refundablePaidAmount, "Refundable paid amount");
        BigDecimal eligibleCredit = returned.min(refundable);

        BigDecimal creditApplied = eligibleCredit.min(replacement);
        BigDecimal actualRefund = eligibleCredit.subtract(creditApplied).setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal amountCollected = replacement.subtract(creditApplied).setScale(2, RoundingMode.UNNECESSARY);

        return new Result(returned, eligibleCredit, replacement, creditApplied, actualRefund, amountCollected);
    }

    private static BigDecimal normalize(BigDecimal value, String label) {
        Objects.requireNonNull(value, label + " is required");
        if (value.compareTo(ZERO) < 0 || value.precision() > 12) {
            throw new IllegalArgumentException(label + " must be a non-negative DECIMAL(12,2) amount");
        }
        try {
            return value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(label + " can have at most two decimal places", exception);
        }
    }

    public record Result(
            BigDecimal returnedValue,
            BigDecimal refundableReturnedValue,
            BigDecimal replacementValue,
            BigDecimal creditApplied,
            BigDecimal actualRefund,
            BigDecimal amountCollected
    ) {
        public Result {
            if (refundableReturnedValue.compareTo(creditApplied.add(actualRefund)) != 0
                    || replacementValue.compareTo(creditApplied.add(amountCollected)) != 0
                    || refundableReturnedValue.compareTo(returnedValue) > 0) {
                throw new IllegalArgumentException("Exchange settlement does not balance");
            }
        }
    }
}
