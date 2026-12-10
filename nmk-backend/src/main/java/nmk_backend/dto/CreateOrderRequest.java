package nmk_backend.dto;


import nmk_backend.dto.StrictJsonRequest;
import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class CreateOrderRequest extends StrictJsonRequest {

    @NotBlank
    @Size(max = 255)
    private String customerName;
    @Email
    @Size(max = 255)
    private String email;
    @NotBlank
    @Pattern(regexp = "[0-9]{10}", message = "Phone number must contain exactly 10 digits")
    private String phone;
    @NotBlank
    @Size(min = 16, max = 100)
    @Pattern(regexp = "[A-Za-z0-9._:-]{16,100}", message = "Checkout idempotency key is invalid")
    private String checkoutIdempotencyKey;

    private boolean whatsappOptIn = false;
    @NotBlank
    @Size(max = 1000)
    private String address;
    @NotBlank
    @Size(max = 255)
    private String city;
    @NotBlank
    @Size(max = 255)
    private String state;
    @NotBlank
    @Pattern(regexp = "[0-9]{6}", message = "PIN code must contain exactly 6 digits")
    private String pincode;

    @NotEmpty
    @Size(max = 100)
    @Valid
    private List<@jakarta.validation.constraints.NotNull @Valid OrderItemRequest> items;

    public String getCustomerName() {
        return customerName;
    }

    public void setCustomerName(String customerName) {
        this.customerName = customerName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getCheckoutIdempotencyKey() {
        return checkoutIdempotencyKey;
    }

    public void setCheckoutIdempotencyKey(String checkoutIdempotencyKey) {
        this.checkoutIdempotencyKey = checkoutIdempotencyKey;
    }

    public boolean isWhatsappOptIn() { return whatsappOptIn; }
    public void setWhatsappOptIn(boolean value) { this.whatsappOptIn = value; }
    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public String getPincode() {
        return pincode;
    }

    public void setPincode(String pincode) {
        this.pincode = pincode;
    }

    public List<OrderItemRequest> getItems() {
        return items;
    }

    public void setItems(List<OrderItemRequest> items) {
        this.items = items;
    }
}