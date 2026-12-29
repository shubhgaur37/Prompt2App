-- Run once if an existing PostgreSQL database still has the old event type check constraint.
-- Fresh databases created by Hibernate already include these values.
BEGIN;
ALTER TABLE chat_events DROP CONSTRAINT IF EXISTS chat_events_type_check;
ALTER TABLE chat_events ADD CONSTRAINT chat_events_type_check
    CHECK (type IN ('THOUGHT', 'MESSAGE', 'FILE_EDIT', 'TOOL_LOG', 'BUILD_ERROR', 'REPAIR'));
COMMIT;
