-- =============================================================================
-- ResourceHub — Migración Flyway V14 (Plano de Organización: reservations)
-- Archivo: db/migration/organization/V14__init_reservations_series.sql
-- Propósito (`TT-057` / `SPEC-FLU-002`):
--   1. Crear `reservations.reservation_series` (`EL-RES-01`, 14 columnas).
--   2. Declarar FK intra-esquema `fk_reservation_series` sobre `reservations.reservation(series_id)`
--      sin referencias inter-esquema (`ADR-007`).
-- =============================================================================

CREATE TABLE IF NOT EXISTS reservations.reservation_series (
    id                    UUID        NOT NULL,
    requester_id          UUID        NOT NULL,
    holder_id             UUID        NOT NULL,
    frequency_code        VARCHAR(15) NOT NULL,
    days_of_week_mask     VARCHAR(20) NULL,
    conflict_policy       VARCHAR(20) NOT NULL,
    local_start_time      TIME        NOT NULL,
    duration_minutes      INTEGER     NOT NULL,
    series_start_date     DATE        NOT NULL,
    series_end_date       DATE        NOT NULL,
    requested_occurrences INTEGER     NOT NULL,
    created_occurrences   INTEGER     NOT NULL,
    skipped_occurrences   INTEGER     NOT NULL,
    created_at            TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_reservation_series PRIMARY KEY (id),
    CONSTRAINT chk_series_freq CHECK (
        frequency_code IN ('DAILY', 'WEEKLY', 'MONTHLY')
    ),
    CONSTRAINT chk_series_conflict_pol CHECK (
        conflict_policy IN ('ALL_OR_NOTHING', 'SKIP_CONFLICTS')
    ),
    CONSTRAINT chk_series_duration CHECK (duration_minutes > 0),
    CONSTRAINT chk_series_dates CHECK (series_start_date <= series_end_date),
    CONSTRAINT chk_series_req_occ CHECK (requested_occurrences >= 1),
    CONSTRAINT chk_series_created_occ CHECK (
        created_occurrences >= 1 AND created_occurrences <= requested_occurrences
    ),
    CONSTRAINT chk_series_skipped_occ CHECK (skipped_occurrences >= 0)
);

CREATE INDEX IF NOT EXISTS idx_reservation_series_holder_created
    ON reservations.reservation_series (holder_id, created_at DESC);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_catalog.pg_constraint
        WHERE conname = 'fk_reservation_series'
    ) THEN
        PERFORM pg_catalog.set_config('search_path', 'reservations, public', true);
        ALTER TABLE reservations.reservation
            ADD CONSTRAINT fk_reservation_series
            FOREIGN KEY (series_id) REFERENCES reservation_series (id) ON DELETE RESTRICT;
    END IF;
END
$$;

COMMENT ON TABLE reservations.reservation_series IS
    'EL-RES-01: Cabecera de serie de reservas recurrentes IANA/DST y política de conflictos (ADR-013, 0 PII).';
