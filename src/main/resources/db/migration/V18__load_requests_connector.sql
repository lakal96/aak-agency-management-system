-- Load requests: a rep asks for stock to be loaded on a lorry; a checker approves the quantities; a small program (the "connector")
-- reads Connect Plus, shows what it would save, and saves it only after a person presses Apply. Nothing here writes to Connect Plus.
CREATE TABLE load_request (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    vehicle_code   VARCHAR(60)  NOT NULL,
    for_date       DATE         NOT NULL,
    requested_by   VARCHAR(100) NOT NULL,
    source         VARCHAR(10)  NOT NULL,
    source_ref     VARCHAR(60)  NOT NULL DEFAULT '',
    status         VARCHAR(12)  NOT NULL,
    approved_by    VARCHAR(100) NULL,
    approved_login VARCHAR(100) NULL,
    approved_at    DATETIME(6)  NULL,
    approval_hash  VARCHAR(64)  NULL,
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_load_request_day (for_date, vehicle_code)
);

CREATE TABLE load_request_line (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    load_request_id BIGINT       NOT NULL,
    line_no         INT          NOT NULL,
    product_name    VARCHAR(200) NOT NULL,
    asked           INT          NOT NULL,
    on_lorry        INT          NULL,
    approved        INT          NOT NULL,
    PRIMARY KEY (id),
    KEY idx_load_request_line (load_request_id, line_no),
    CONSTRAINT fk_load_request_line FOREIGN KEY (load_request_id) REFERENCES load_request (id) ON DELETE CASCADE
);

CREATE TABLE connector_job (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    load_request_id    BIGINT        NOT NULL,
    job_type           VARCHAR(20)   NOT NULL,
    status             VARCHAR(16)   NOT NULL,
    approval_hash      VARCHAR(64)   NOT NULL,
    plan_json          LONGTEXT      NULL,
    fingerprint        VARCHAR(64)   NULL,
    error              VARCHAR(1000) NULL,
    unsure             BIT           NOT NULL DEFAULT 0,
    steps_json         LONGTEXT      NULL,
    created_by         VARCHAR(100)  NOT NULL,
    applied_by         VARCHAR(100)  NULL,
    applied_login      VARCHAR(100)  NULL,
    override_note      VARCHAR(200)  NULL,
    created_at         DATETIME(6)   NOT NULL,
    claimed_at         DATETIME(6)   NULL,
    prepared_at        DATETIME(6)   NULL,
    apply_requested_at DATETIME(6)   NULL,
    finished_at        DATETIME(6)   NULL,
    PRIMARY KEY (id),
    KEY idx_connector_job_status (status),
    KEY idx_connector_job_request (load_request_id),
    CONSTRAINT fk_connector_job_request FOREIGN KEY (load_request_id) REFERENCES load_request (id) ON DELETE CASCADE
);

CREATE TABLE connector_heartbeat (
    id        BIGINT       NOT NULL,
    last_seen DATETIME(6)  NULL,
    signed_in BIT          NULL,
    note      VARCHAR(300) NULL,
    PRIMARY KEY (id)
);
INSERT INTO connector_heartbeat (id) VALUES (1);
