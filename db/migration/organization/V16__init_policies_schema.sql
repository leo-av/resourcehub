-- =============================================================================
-- ResourceHub — Migración Flyway V16 (Plano de Organización: policies)
-- Archivo: db/migration/organization/V16__init_policies_schema.sql
-- Propósito (`TT-065` / `SPEC-POL-001`):
--   1. Crear `policies.policy_rule` (`EL-POL-01`, 13 columnas) para los 6 tipos
--      canónicos de políticas (`D-20`, `RF-POL-001`).
--   2. Crear `policies.penalty_record` (`EL-POL-02`, 14 columnas) con FK
--      intra-esquema `fk_penalty_policy` (`ADR-007`) e índice parcial
--      `idx_penalty_active_holder` para verificación `PENALTY_ACTIVE`.
-- =============================================================================

CREATE TABLE IF NOT EXISTS policies.policy_rule (
    id                 UUID         NOT NULL,
    code               VARCHAR(60)  NOT NULL,
    name               VARCHAR(150) NOT NULL,
    policy_type        VARCHAR(20)  NOT NULL,
    target_scope       VARCHAR(20)  NOT NULL,
    target_id          UUID         NULL,
    applies_to_role    VARCHAR(10)  NULL,
    parameters_json    JSONB        NOT NULL,
    version            INTEGER      NOT NULL DEFAULT 1,
    is_active          BOOLEAN      NOT NULL DEFAULT TRUE,
    created_by_user_id UUID         NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    updated_at         TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_policy_rule PRIMARY KEY (id),
    CONSTRAINT uq_policy_rule_code UNIQUE (code),
    CONSTRAINT chk_policy_type CHECK (
        policy_type IN ('BOOKING_WINDOW', 'QUOTA', 'CANCELLATION', 'PRIORITY', 'APPROVAL_RULE', 'PENALTY')
    ),
    CONSTRAINT chk_policy_target_scope CHECK (
        target_scope IN ('ORGANIZATION', 'RESOURCE_TYPE', 'RESOURCE')
    ),
    CONSTRAINT chk_policy_target_id CHECK (
        (target_scope = 'ORGANIZATION' AND target_id IS NULL)
            OR (target_scope <> 'ORGANIZATION' AND target_id IS NOT NULL)
    ),
    CONSTRAINT chk_policy_role CHECK (
        applies_to_role IS NULL OR applies_to_role IN ('US', 'EM', 'MG', 'AD')
    ),
    CONSTRAINT chk_policy_version CHECK (version >= 1),
    CONSTRAINT chk_policy_updated_at CHECK (updated_at >= created_at)
);

CREATE INDEX IF NOT EXISTS idx_policy_rule_active_type
    ON policies.policy_rule (is_active, policy_type, target_scope, target_id);

CREATE TABLE IF NOT EXISTS policies.penalty_record (
    id                   UUID         NOT NULL,
    holder_id            UUID         NOT NULL,
    reservation_id       UUID         NOT NULL,
    policy_id            UUID         NOT NULL,
    penalty_effect       VARCHAR(25)  NOT NULL,
    status               VARCHAR(15)  NOT NULL DEFAULT 'ACTIVE',
    effective_from       TIMESTAMPTZ  NOT NULL,
    effective_until      TIMESTAMPTZ  NULL,
    penalty_amount_minor BIGINT       NULL,
    currency_code        CHAR(3)      NULL,
    revoked_by_user_id   UUID         NULL,
    revocation_reason    VARCHAR(500) NULL,
    revoked_at           TIMESTAMPTZ  NULL,
    created_at           TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_penalty_record PRIMARY KEY (id),
    CONSTRAINT chk_penalty_effect CHECK (
        penalty_effect IN ('WARNING', 'TEMPORARY_RESTRICTION', 'QUOTA_DEBIT', 'CHARGE')
    ),
    CONSTRAINT chk_penalty_status CHECK (
        status IN ('ACTIVE', 'EXPIRED', 'REVOKED')
    ),
    CONSTRAINT chk_penalty_until CHECK (
        effective_until IS NULL OR effective_until > effective_from
    ),
    CONSTRAINT chk_penalty_amount CHECK (
        penalty_amount_minor IS NULL OR penalty_amount_minor >= 0
    ),
    CONSTRAINT chk_penalty_revoked CHECK (
        (status = 'REVOKED') = (revoked_by_user_id IS NOT NULL AND revoked_at IS NOT NULL)
    )
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_catalog.pg_constraint
        WHERE conname = 'fk_penalty_policy'
    ) THEN
        PERFORM pg_catalog.set_config('search_path', 'policies, public', true);
        ALTER TABLE policies.penalty_record
            ADD CONSTRAINT fk_penalty_policy
            FOREIGN KEY (policy_id) REFERENCES policy_rule (id) ON DELETE RESTRICT;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_penalty_active_holder
    ON policies.penalty_record (holder_id, effective_until)
    WHERE status = 'ACTIVE';

CREATE INDEX IF NOT EXISTS idx_penalty_reservation
    ON policies.penalty_record (reservation_id);

COMMENT ON TABLE policies.policy_rule IS
    'EL-POL-01: Catálogo unificado de los 6 tipos canónicos de políticas (D-20, RF-POL-001, SPEC-POL-001).';

COMMENT ON TABLE policies.penalty_record IS
    'EL-POL-02: Registro de penalizaciones sobre holder_id y revocaciones auditadas (D-22, RF-POL-002).';
