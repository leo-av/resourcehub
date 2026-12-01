-- =============================================================================
-- ResourceHub — Migración Flyway V11 (Plano de Plataforma: platform_catalog)
-- Archivo: db/migration/platform/V11__init_platform_provisioning_and_audit.sql
-- Propósito (`TT-032` / `SPEC-ORG-001` / `SPEC-ORG-002`):
--   1. Crear `platform_catalog.provisioning_step` (`EL-PLAT-02`, 9 columnas,
--      fk intra-esquema a `organization`).
--   2. Crear `platform_catalog.platform_admin` (`EL-PLAT-03`, 7 columnas, ACT-PA).
--   3. Crear `platform_catalog.platform_audit_log` (`EL-PLAT-04`, 9 columnas)
--      protegida físicamente con trigger append-only (`RN-TRA-004`).
-- =============================================================================

-- 1. Tabla `platform_catalog.provisioning_step` (EL-PLAT-02, 9 columnas)
CREATE TABLE IF NOT EXISTS platform_catalog.provisioning_step (
    id                UUID        NOT NULL,
    organization_id   UUID        NOT NULL,
    step_order        SMALLINT    NOT NULL,
    step_code         VARCHAR(30) NOT NULL,
    status            VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count     INTEGER     NOT NULL DEFAULT 0,
    last_error_detail TEXT        NULL,
    started_at        TIMESTAMPTZ NULL,
    completed_at      TIMESTAMPTZ NULL,
    CONSTRAINT pk_provisioning_step PRIMARY KEY (id),
    CONSTRAINT uq_prov_step_org_code UNIQUE (organization_id, step_code),
    CONSTRAINT chk_prov_step_order CHECK (step_order BETWEEN 1 AND 6),
    CONSTRAINT chk_prov_step_code CHECK (
        step_code IN (
            'REGISTER',
            'CREATE_DATABASE',
            'MIGRATE',
            'SEED',
            'CREATE_ADMIN',
            'ACTIVATE'
        )
    ),
    CONSTRAINT chk_prov_step_status CHECK (
        status IN ('PENDING', 'IN_PROGRESS', 'COMPLETED', 'FAILED')
    ),
    CONSTRAINT chk_prov_step_attempt CHECK (attempt_count >= 0)
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_catalog.pg_constraint
        WHERE conname = 'fk_prov_step_org'
    ) THEN
        PERFORM pg_catalog.set_config('search_path', 'platform_catalog, public', true);
        ALTER TABLE platform_catalog.provisioning_step
            ADD CONSTRAINT fk_prov_step_org
            FOREIGN KEY (organization_id) REFERENCES organization (id) ON DELETE RESTRICT;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_prov_step_org_order
    ON platform_catalog.provisioning_step (organization_id, step_order ASC);

COMMENT ON TABLE platform_catalog.provisioning_step IS
    'EL-PLAT-02: Pasos idempotentes y reanudables de aprovisionamiento multi-tenant (PF-01, D-30).';

-- 2. Tabla `platform_catalog.platform_admin` (EL-PLAT-03, 7 columnas, ACT-PA)
CREATE TABLE IF NOT EXISTS platform_catalog.platform_admin (
    id            UUID         NOT NULL,
    email         VARCHAR(254) NOT NULL,
    full_name     VARCHAR(150) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ  NOT NULL,
    updated_at    TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_platform_admin PRIMARY KEY (id),
    CONSTRAINT uq_platform_admin_email UNIQUE (email),
    CONSTRAINT chk_pa_email_not_blank CHECK (char_length(trim(email)) > 2),
    CONSTRAINT chk_pa_name_not_blank CHECK (char_length(trim(full_name)) > 0),
    CONSTRAINT chk_pa_hash_not_blank CHECK (char_length(trim(password_hash)) > 0),
    CONSTRAINT chk_pa_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT chk_pa_updated CHECK (updated_at >= created_at)
);

COMMENT ON TABLE platform_catalog.platform_admin IS
    'EL-PLAT-03: Administradores exclusivos del Plano de Plataforma (ACT-PA, RNF-TEN-003).';

-- 3. Tabla `platform_catalog.platform_audit_log` (EL-PLAT-04, 9 columnas, append-only)
CREATE TABLE IF NOT EXISTS platform_catalog.platform_audit_log (
    id                     UUID        NOT NULL,
    correlation_id         VARCHAR(64) NOT NULL,
    platform_admin_id      UUID        NULL,
    target_organization_id UUID        NULL,
    operation_code         VARCHAR(50) NOT NULL,
    outcome                VARCHAR(15) NOT NULL,
    rejection_category     VARCHAR(40) NULL,
    details_json           JSONB       NOT NULL,
    occurred_at            TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_platform_audit_log PRIMARY KEY (id),
    CONSTRAINT chk_plat_aud_outcome CHECK (outcome IN ('ACCEPTED', 'REJECTED')),
    CONSTRAINT chk_plat_aud_rej_cat CHECK (
        (outcome = 'ACCEPTED' AND rejection_category IS NULL)
        OR (outcome = 'REJECTED' AND rejection_category IS NOT NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_plat_audit_occurred
    ON platform_catalog.platform_audit_log (occurred_at DESC, outcome, operation_code);

DROP TRIGGER IF EXISTS trg_prevent_append_only_mutation ON platform_catalog.platform_audit_log;
CREATE TRIGGER trg_prevent_append_only_mutation
    BEFORE UPDATE OR DELETE ON platform_catalog.platform_audit_log
    FOR EACH ROW
    EXECUTE FUNCTION public.prevent_append_only_mutation();

COMMENT ON TABLE platform_catalog.platform_audit_log IS
    'EL-PLAT-04: Pista de auditoría inmutable append-only del Plano de Plataforma (RN-TRA-004).';
