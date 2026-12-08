package nmk_backend.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonMappingException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class CheckoutJsonContractTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void rejectsUnknownPosCheckoutField() {
        assertThrows(JsonMappingException.class, () -> mapper.readValue(
                "{\"locationId\":1,\"shiftId\":2,\"customerName\":\"A\",\"customerPhone\":\"9876543210\",\"idempotencyKey\":\"k\",\"items\":[],\"payments\":[],\"customerNmae\":\"renamed\"}",
                PosCheckoutRequest.class));
    }

    @Test
    void rejectsUnknownNestedPosItemField() {
        assertThrows(JsonMappingException.class, () -> mapper.readValue(
                "{\"locationId\":1,\"shiftId\":2,\"customerName\":\"A\",\"customerPhone\":\"9876543210\",\"idempotencyKey\":\"k\",\"items\":[{\"productId\":1,\"variantId\":1,\"quantity\":1,\"quanity\":2}],\"payments\":[]}",
                PosCheckoutRequest.class));
    }

    @Test
    void rejectsUnknownNestedPosPaymentField() {
        assertThrows(JsonMappingException.class, () -> mapper.readValue(
                "{\"locationId\":1,\"shiftId\":2,\"customerName\":\"A\",\"customerPhone\":\"9876543210\",\"idempotencyKey\":\"k\",\"items\":[],\"payments\":[{\"paymentMethod\":\"CASH\",\"amount\":10,\"paymentRefernce\":\"x\"}]}",
                PosCheckoutRequest.class));
    }

    @Test
    void rejectsUnknownOnlineCheckoutAndItemFields() {
        assertThrows(JsonMappingException.class, () -> mapper.readValue(
                "{\"customerName\":\"A\",\"phone\":\"9876543210\",\"checkoutIdempotencyKey\":\"checkout-validation-0001\",\"address\":\"Street\",\"city\":\"Town\",\"state\":\"TN\",\"pincode\":\"604201\",\"items\":[],\"customerNmae\":\"renamed\"}",
                CreateOrderRequest.class));
        assertThrows(JsonMappingException.class, () -> mapper.readValue(
                "{\"customerName\":\"A\",\"phone\":\"9876543210\",\"checkoutIdempotencyKey\":\"checkout-validation-0001\",\"address\":\"Street\",\"city\":\"Town\",\"state\":\"TN\",\"pincode\":\"604201\",\"items\":[{\"productId\":1,\"variantId\":1,\"quantity\":1,\"quanity\":2}]}",
                CreateOrderRequest.class));
    }

    @Test
    void rejectsUnknownPaymentVerificationField() {
        assertThrows(JsonMappingException.class, () -> mapper.readValue(
                "{\"razorpayOrderId\":\"order_123\",\"razorpayPaymentId\":\"pay_123\",\"razorpaySignature\":\"" + "a".repeat(64) + "\",\"paymentId\":\"renamed\"}",
                VerifyPaymentRequest.class));
    }
}
