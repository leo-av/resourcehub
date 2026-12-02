-- =============================================================================
-- ResourceHub — Migración Flyway V12 (Plano de Organización: events)
-- Archivo: db/migration/organization/V12__init_events_outbox_idempotency.sql
-- Propósito (`TT-052`, `TT-053`, `TT-054` / `SPEC-EVT-001..003`):
--   1. Crear `events.idempotent_operation` (`EL-EVT-01`, 9 columnas, `uq_idemp_actor_op_key`).
--   2. Crear `events.domain_event_outbox` (`EL-EVT-02`, 13 columnas, índice parcial `SKIP LOCKED`).
--   3. Crear `events.notification_dispatch` (`EL-EVT-03`, 9 columnas, FK intra-esquema).
--   4. Mantener 0 PII (`ADR-015`) y 0 FKs inter-esquema (`ADR-007`).
-- =============================================================================

-- 1. Tabla `events.idempotent_operation` (EL-EVT-01, 9 columnas)
CREATE TABLE IF NOT EXISTS events.idempotent_operation (
    id                 UUID         NOT NULL,
    actor_id           VARCHAR(100) NOT NULL,
    operation_code     VARCHAR(60)  NOT NULL,
    idempotency_key    VARCHAR(128) NOT NULL,
    payload_hash       CHAR(64)     NOT NULL,
    response_outcome   VARCHAR(40)  NOT NULL,
    response_body_json JSONB        NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    expires_at         TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_idempotent_operation PRIMARY KEY (id),
    CONSTRAINT uq_idemp_actor_op_key UNIQUE (actor_id, operation_code, idempotency_key),
    CONSTRAINT chk_idemp_hash_hex CHECK (payload_hash ~ '^[a-f0-9]{64}$'),
    CONSTRAINT chk_idemp_expiry CHECK (expires_at > created_at)
);

COMMENT ON TABLE events.idempotent_operation IS
    'EL-EVT-01: Control transaccional de idempotencia HTTP con huella SHA-256 (DTD-006, DM-04, 0 PII).';

-- 2. Tabla `events.domain_event_outbox` (EL-EVT-02, 13 columnas)
CREATE TABLE IF NOT EXISTS events.domain_event_outbox (
    id              UUID        NOT NULL,
    organization_id UUID        NOT NULL,
    aggregate_type  VARCHAR(40) NOT NULL,
    aggregate_id    UUID        NOT NULL,
    event_type      VARCHAR(80) NOT NULL,
    schema_version  INTEGER     NOT NULL,
    payload_json    JSONB       NOT NULL,
    correlation_id  VARCHAR(64) NOT NULL,
    publish_status  VARCHAR(20) NOT NULL,
    retry_count     INTEGER     NOT NULL,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    occurred_at     TIMESTAMPTZ NOT NULL,
    published_at    TIMESTAMPTZ NULL,
    CONSTRAINT pk_domain_event_outbox PRIMARY KEY (id),
    CONSTRAINT chk_outbox_schema_ver CHECK (schema_version >= 1),
    CONSTRAINT chk_outbox_pub_status CHECK (publish_status IN ('PENDING', 'PUBLISHED', 'DEAD_LETTER')),
    CONSTRAINT chk_outbox_retries CHECK (retry_count >= 0)
);

CREATE INDEX IF NOT EXISTS idx_outbox_pending_attempt
    ON events.domain_event_outbox (next_attempt_at ASC)
    WHERE publish_status = 'PENDING';

COMMENT ON TABLE events.domain_event_outbox IS
    'EL-EVT-02: Transactional Outbox de eventos de dominio versionados sin PII (ADR-009, DEC-073).';

-- 3. Tabla `events.notification_dispatch` (EL-EVT-03, 9 columnas)
CREATE TABLE IF NOT EXISTS events.notification_dispatch (
    id                UUID        NOT NULL,
    source_event_id   UUID        NOT NULL,
    recipient_user_id UUID        NOT NULL,
    notification_type VARCHAR(60) NOT NULL,
    channel_code      VARCHAR(20) NOT NULL,
    status            VARCHAR(20) NOT NULL,
    retry_count       INTEGER     NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    sent_at           TIMESTAMPTZ NULL,
    CONSTRAINT pk_notification_dispatch PRIMARY KEY (id),
    CONSTRAINT uq_notif_event_recipient_chan UNIQUE (source_event_id, recipient_user_id, channel_code),
    CONSTRAINT chk_notif_channel CHECK (channel_code IN ('IN_APP', 'EMAIL', 'WEBHOOK')),
    CONSTRAINT chk_notif_status CHECK (status IN ('PENDING', 'SENT', 'FAILED_PERMANENT')),
    CONSTRAINT chk_notif_retries CHECK (retry_count >= 0)
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_catalog.pg_constraint
        WHERE conname = 'fk_notif_source_event'
    ) THEN
        PERFORM pg_catalog.set_config('search_path', 'events, public', true);
        ALTER TABLE events.notification_dispatch
            ADD CONSTRAINT fk_notif_source_event
            FOREIGN KEY (source_event_id) REFERENCES domain_event_outbox (id) ON DELETE RESTRICT;
    END IF;
END
$$;

COMMENT ON TABLE events.notification_dispatch IS
    'EL-EVT-03: Registro idempotente de despacho asíncrono de notificaciones con recipient_user_id opaco (0 PII, OPEN-09).';
