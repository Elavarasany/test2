-- NMK Opticals — POS schema reconciliation 036: use the backend's canonical shift status.
--
-- MANUAL MIGRATION. Back up the database before running. Test on a restore first.
-- Run once only on installations that have the legacy shift_status/open_register_id
-- columns and uk_pos_shifts_one_open_per_register unique index.
--
-- The application reads and writes pos_shifts.status. The legacy generated column
-- was based on shift_status, which can remain OPEN after the application closes a
-- shift by setting status=CLOSED. That stale generated value incorrectly reserves
-- the register and blocks the next shift.
--
-- Preflight: this query MUST return no rows before applying the ALTER TABLE below.
-- If it returns rows, reconcile duplicate OPEN shifts before proceeding; do not
-- delete shift or cash-movement history.
SELECT
    register_id,
    COUNT(*) AS open_shift_count,
    GROUP_CONCAT(id ORDER BY id) AS shift_ids
FROM pos_shifts
WHERE status = 'OPEN'
GROUP BY register_id
HAVING COUNT(*) > 1;

-- Rebuild the generated register reservation from the canonical status column.
-- The existing unique index is recreated with the same name. The ordinary
-- register/status index is also aligned with the repository queries.
ALTER TABLE pos_shifts
    DROP INDEX uk_pos_shifts_one_open_per_register,
    DROP INDEX idx_pos_shifts_register_status,
    DROP COLUMN open_register_id,
    ADD COLUMN open_register_id BIGINT
        GENERATED ALWAYS AS (
            CASE WHEN status = 'OPEN' THEN register_id ELSE NULL END
        ) STORED,
    ADD UNIQUE KEY uk_pos_shifts_one_open_per_register (open_register_id),
    ADD INDEX idx_pos_shifts_register_status (register_id, status);

-- Verification: closed shifts should have NULL open_register_id; an OPEN shift
-- should reserve its register_id. Legacy shift_status is retained for compatibility
-- but is no longer used for register uniqueness or by the backend.
SELECT
    id,
    register_id,
    shift_status AS legacy_shift_status,
    status AS canonical_status,
    open_register_id,
    idempotency_key,
    opened_at,
    closed_at
FROM pos_shifts
ORDER BY register_id, id;

SHOW INDEX FROM pos_shifts;
