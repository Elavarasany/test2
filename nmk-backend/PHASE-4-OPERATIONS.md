# Phase 4 — Operational monitoring and recovery

## Scope

This phase adds safe health probes and structured request-failure signals. It does not deploy the service or configure an external paging provider.

## Health endpoints

- `GET /actuator/health` — public aggregate health only; component details are hidden.
- `GET /actuator/info` — public build/application information endpoint.
- Liveness and readiness health groups are enabled by Spring Boot Actuator.
- No environment, configuration, beans, heap dump, thread dump, or metrics endpoints are exposed over HTTP.

Use the aggregate health endpoint for the hosting platform's HTTP health check. A failed database dependency should make readiness unhealthy rather than report a false healthy state.

## Request correlation and log signals

Every HTTP response includes `X-Request-Id`. A safe caller-supplied ID is retained; invalid or oversized values are replaced with a generated UUID.

The request observability filter emits these structured message keys:

- `http_server_error` — HTTP response status 500 or above.
- `http_request_exception` — an exception escaped the servlet request chain.
- `http_slow_request` — request duration reached 3 seconds or more.

Each event includes request ID, HTTP method, path, status when available, and duration. Query strings, request bodies, authorization headers, and customer data are deliberately excluded.

## Alert rules to configure in the hosting log monitor

Configure host log alerts as listed below, or set `MONITORING_ALERT_WEBHOOK_URL` (and optionally `MONITORING_ALERT_WEBHOOK_TOKEN`) to a trusted JSON webhook receiver. The backend sends asynchronous alerts for server errors, escaped request exceptions, and slow requests. Delivery is disabled when no URL is configured and globally throttled to one outbound alert per 30 seconds to prevent alert storms.

The webhook payload contains only source, event, severity, request ID, method, path, HTTP status, duration, and timestamp. It excludes query strings, request bodies, credentials, and customer data. Verify the receiving webhook's expected JSON schema before enabling it.

Create host alerts for:
1. Any `http_server_error` or `http_request_exception` event (critical).
2. Repeated `http_slow_request` events over a rolling 5-minute window (warning).
3. Health endpoint returning a non-2xx status (critical).

Route critical alerts to the operator on call and warnings to the maintenance queue. Tune thresholds after observing normal traffic; do not alert on every 4xx response.

## Frontend recovery

- Route-level and feature-level React error boundaries prevent one render failure from blanking unrelated routes.
- POS API calls now share one request client with readable network errors, HTTP status handling, session-expiry handling, and correlation ID propagation in error objects.
- Financial, checkout, refund, and stock-changing operations are never automatically retried. The operator must refresh and verify the operation outcome before retrying.

## Rollout checklist

1. Deploy backend and frontend code through the normal release process.
2. Configure the host health check to use `/actuator/health`.
3. Add the log alert rules above in the hosting provider.
4. Confirm the response `X-Request-Id` matches the request ID in server logs.
5. Trigger a controlled staging-only failing request and confirm the alert path.
6. Keep production rollout separate from the Phase 3 manual database migrations and inventory costing reconciliation.
