package nmk_backend.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class DirectGoodsReceiptServiceCostValidationTest {

    @Test
    void acceptsPurchaseCostsRepresentableByTheReceiptSchema() {
        assertEquals(new BigDecimal("12.34"),
                DirectGoodsReceiptService.validatePurchaseUnitCost(new BigDecimal("12.34"), 4));
        assertEquals(new BigDecimal("12.34"),
                DirectGoodsReceiptService.validatePurchaseUnitCost(new BigDecimal("12.3400"), 4));
        assertEquals(new BigDecimal("0.00"),
                DirectGoodsReceiptService.validatePurchaseUnitCost(new BigDecimal("0"), 0));
    }

    @Test
    void rejectsPurchaseCostsThatWouldBeRoundedByTheDatabase() {
        assertThrows(IllegalArgumentException.class,
                () -> DirectGoodsReceiptService.validatePurchaseUnitCost(new BigDecimal("12.345"), 4));
        assertThrows(IllegalArgumentException.class,
                () -> DirectGoodsReceiptService.validatePurchaseUnitCost(new BigDecimal("0.001"), 0));
    }

    @Test
    void rejectsCostsOutsideTheDecimalColumnRange() {
        assertThrows(IllegalArgumentException.class,
                () -> DirectGoodsReceiptService.validatePurchaseUnitCost(new BigDecimal("10000000000.00"), 1));
        assertThrows(IllegalArgumentException.class,
                () -> DirectGoodsReceiptService.validatePurchaseUnitCost(new BigDecimal("-1.00"), 1));
    }

    @Test
    void acceptedStockCannotHaveZeroCost() {
        assertThrows(IllegalArgumentException.class,
                () -> DirectGoodsReceiptService.validatePurchaseUnitCost(BigDecimal.ZERO, 1));
    }
}
