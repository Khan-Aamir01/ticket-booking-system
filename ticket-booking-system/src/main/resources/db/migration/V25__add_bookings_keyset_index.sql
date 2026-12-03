-- ============================================================================
-- V25__add_bookings_keyset_index.sql
-- ============================================================================

-- Composite B-Tree index supporting O(log N) keyset pagination on global bookings feed (created_at, id)
CREATE INDEX idx_bookings_created_id ON bookings(created_at, id);

-- Composite B-Tree index supporting O(log N) per-customer keyset pagination without sorting
CREATE INDEX idx_bookings_user_created_id ON bookings(user_id, created_at, id);
