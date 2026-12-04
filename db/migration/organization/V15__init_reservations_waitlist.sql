-- =============================================================================
-- ResourceHub — Migración Flyway V15 (Plano de Organización: reservations)
-- Archivo: db/migration/organization/V15__init_reservations_waitlist.sql
-- Propósito (`TT-059` / `TT-060` / `SPEC-FLU-003`):
--   1. Crear `reservations.waitlist_entry` (`EL-RES-05`, 14 columnas).
--   2. Índice parcial `idx_waitlist_active_promo_order` para selección O(1)
--      por `(priority_score DESC, created_at ASC, id ASC)`.
--   3. Declarar FK intra-esquema `fk_waitlist_offered_res` (`ADR-007`).
-- =============================================================================

CREATE TABLE IF NOT EXISTS reservations.waitlist_entry (
    id                     UUID        NOT NULL,
    resource_id            UUID        NOT NULL,
    holder_id              UUID        NOT NULL,
    requester_id           UUID        NOT NULL,
    start_at               TIMESTAMPTZ NOT NULL,
    end_at                 TIMESTAMPTZ NOT NULL,
    requested_units        INTEGER     NOT NULL,
    priority_score         INTEGER     NOT NULL,
    promotion_mode         VARCHAR(15) NOT NULL,
    status                 VARCHAR(15) NOT NULL,
    offered_reservation_id UUID        NULL,
    offer_expires_at       TIMESTAMPTZ NULL,
    created_at             TIMESTAMPTZ NOT NULL,
    updated_at             TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_waitlist_entry PRIMARY KEY (id),
    CONSTRAINT chk_waitlist_interval CHECK (start_at < end_at),
    CONSTRAINT chk_waitlist_units CHECK (requested_units >= 1),
    CONSTRAINT chk_waitlist_mode CHECK (promotion_mode IN ('AUTOMATIC', 'OFFER')),
    CONSTRAINT chk_waitlist_status CHECK (
        status IN ('ACTIVA', 'OFRECIDA', 'ACEPTADA', 'CADUCADA', 'RETIRADA')
    ),
    CONSTRAINT chk_waitlist_offer_exp CHECK (
        status <> 'OFRECIDA' OR offer_expires_at IS NOT NULL
    )
);

CREATE INDEX IF NOT EXISTS idx_waitlist_active_promo_order
    ON reservations.waitlist_entry (resource_id, start_at, priority_score DESC, created_at ASC, id ASC)
    WHERE status = 'ACTIVA';

CREATE INDEX IF NOT EXISTS idx_waitlist_holder_status
    ON reservations.waitlist_entry (holder_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_waitlist_offered_expires
    ON reservations.waitlist_entry (offer_expires_at)
    WHERE status = 'OFRECIDA';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_catalog.pg_constraint
        WHERE conname = 'fk_waitlist_offered_res'
    ) THEN
        PERFORM pg_catalog.set_config('search_path', 'reservations, public', true);
        ALTER TABLE reservations.waitlist_entry
            ADD CONSTRAINT fk_waitlist_offered_res
            FOREIGN KEY (offered_reservation_id) REFERENCES reservation (id) ON DELETE RESTRICT;
    END IF;
END
$$;

COMMENT ON TABLE reservations.waitlist_entry IS
    'EL-RES-05: Cola de lista de espera sin retención (ACTIVA consumo 0) y promoción ordenada (PF-09, AC-017).';
