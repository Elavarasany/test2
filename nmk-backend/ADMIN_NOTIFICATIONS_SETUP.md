# NMK Admin Notifications Setup

## What is implemented

- A persistent notification is created for each newly committed website order and customer appointment booking.
- Notifications are owned by the admin account and shared across its signed-in devices.
- The Orders and Appointments sidebar badges show unread notifications, not the total number of pending records.
- Opening Orders marks that account's order notifications as read; opening Appointments marks its appointment notifications as read. The read state is shared across devices.
- Open admin pages refresh unread counts every 15 seconds.
- Browser Web Push delivers a system notification while the website is closed, after that browser/device has been registered.
- Clicking a push notification opens the corresponding Orders or Appointments workspace.

Status changes, order confirmation, appointment confirmation, and checkout idempotent retries do not create new notifications.

## Required backend configuration

1. Generate a VAPID key pair in a terminal:

   `npx web-push generate-vapid-keys`

2. Keep the private key secret. Do not commit either populated key to GitHub.
3. Add these environment variables to the backend runtime (for local development, use IntelliJ Run Configuration → Environment variables):

   - `APP_NOTIFICATIONS_VAPID_PUBLIC_KEY`
   - `APP_NOTIFICATIONS_VAPID_PRIVATE_KEY`
   - `APP_NOTIFICATIONS_VAPID_SUBJECT` (for example, `mailto:admin@nmkopticals.com`)

4. Apply Flyway migration `V48__create_admin_notifications_and_push_subscriptions.sql` using the project's approved database migration process. This change only adds notification and push-subscription tables; it does not alter orders, appointments, inventory, or financial records.

## Browser/device setup

1. Run the backend with the VAPID environment variables.
2. Run the frontend and sign in as an admin.
3. Click **Enable desktop alerts** on each browser/device where push delivery is required.
4. Allow notifications when the browser asks.

Production browser push requires HTTPS. Localhost is treated as a secure context by modern browsers for development. Browser/OS notification settings must also allow notifications.

## Verification checklist

- Create a new website checkout using a fresh checkout key. One ORDER notification should be stored.
- Book a new appointment. One APPOINTMENT notification should be stored.
- Open Orders on one device and confirm its unread badge clears on another device after the next refresh.
- Repeat for Appointments.
- With push enabled, close the admin website and create a new order or appointment from the customer-facing site. The registered device should receive a system notification.
- Click the system notification and confirm it opens the correct admin section.

The migration has been committed but has not been applied to any database. Push delivery has not been runtime-tested; it requires real VAPID keys, a migrated database, browser permission, and an HTTPS deployment for production.
