package nmk_backend.service;

public record AdminNotificationEvent(
        String type,
        String title,
        String body,
        String targetPath,
        String entityId
) {
    public static final String ORDER = "ORDER";
    public static final String APPOINTMENT = "APPOINTMENT";
}