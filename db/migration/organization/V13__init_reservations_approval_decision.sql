-- =============================================================================
-- ResourceHub — Migración Flyway V13 (Plano de Organización: reservations)
-- Archivo: db/migration/organization/V13__init_reservations_approval_decision.sql
-- Propósito (`TT-055` / `SPEC-FLU-001`):
--   1. Crear `reservations.approval_decision` (`EL-RES-04`, 7 columnas).
--   2. Garantizar única decisión final por reserva (`uq_approval_decision_reservation`).
--   3. Declarar FK intra-esquema sin referencias inter-esquema (`ADR-007`).
-- =============================================================================

CREATE TABLE IF NOT EXISTS reservations.approval_decision (
    id               UUID         NOT NULL,
    reservation_id   UUID         NOT NULL,
    approver_user_id UUID         NOT NULL,
    approver_scope   VARCHAR(25)  NOT NULL,
    decision         VARCHAR(15)  NOT NULL,
    reason           VARCHAR(500) NULL,
    decided_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_approval_decision PRIMARY KEY (id),
    CONSTRAINT uq_approval_decision_reservation UNIQUE (reservation_id),
    CONSTRAINT chk_appr_scope CHECK (
        approver_scope IN ('AMB_02_PROFESSIONAL', 'AMB_03_MANAGEMENT')
    ),
    CONSTRAINT chk_appr_decision CHECK (
        decision IN ('APPROVED', 'REJECTED')
    ),
    CONSTRAINT chk_appr_rejected_reason CHECK (
        decision <> 'REJECTED' OR (reason IS NOT NULL AND char_length(btrim(reason)) > 0)
    )
);

CREATE INDEX IF NOT EXISTS idx_approval_decision_approver_time
    ON reservations.approval_decision (approver_user_id, decided_at DESC);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_catalog.pg_constraint
        WHERE conname = 'fk_approval_reservation'
    ) THEN
        PERFORM pg_catalog.set_config('search_path', 'reservations, public', true);
        ALTER TABLE reservations.approval_decision
            ADD CONSTRAINT fk_approval_reservation
            FOREIGN KEY (reservation_id) REFERENCES reservation (id) ON DELETE RESTRICT;
    END IF;
END
$$;

COMMENT ON TABLE reservations.approval_decision IS
    'EL-RES-04: Registro inmutable de decisión de aprobación o rechazo de reservas PENDING (D-17, 0 PII).';
