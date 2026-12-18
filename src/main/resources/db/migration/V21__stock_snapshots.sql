-- AAK's own read-only copy of what Connect Plus says about stock, each reading stamped "as of" a time
CREATE TABLE stock_snapshot (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    scope            VARCHAR(40)   NOT NULL,
    taken_at         DATETIME(6)   NOT NULL,
    as_of_date       DATE          NOT NULL,
    source_screen    VARCHAR(80)   NOT NULL,
    total_packs      BIGINT        NOT NULL,
    total_selling    DECIMAL(16,2) NULL,
    total_cost       DECIMAL(16,2) NULL,
    status           VARCHAR(10)   NOT NULL,
    note             VARCHAR(300)  NULL,
    previous_id      BIGINT        NULL,
    delta_packs      BIGINT        NULL,
    PRIMARY KEY (id),
    KEY idx_stock_snapshot_scope (scope, taken_at)
);

CREATE TABLE stock_snapshot_line (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    snapshot_id   BIGINT        NOT NULL,
    product_name  VARCHAR(200)  NOT NULL,
    packs         BIGINT        NOT NULL,
    selling_price DECIMAL(12,2) NULL,
    cost_price    DECIMAL(12,2) NULL,
    PRIMARY KEY (id),
    KEY idx_stock_snapshot_line_snapshot (snapshot_id),
    CONSTRAINT fk_stock_snapshot_line FOREIGN KEY (snapshot_id) REFERENCES stock_snapshot (id) ON DELETE CASCADE
);

CREATE TABLE day_flags (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    for_date     DATE         NOT NULL,
    vehicle_code VARCHAR(60)  NOT NULL,
    loading      BOOLEAN      NOT NULL,
    reservation  BOOLEAN      NOT NULL,
    unloading    BOOLEAN      NOT NULL,
    rd_sales     BOOLEAN      NOT NULL,
    day_end      BOOLEAN      NOT NULL,
    read_at      DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_day_flags (for_date, vehicle_code)
);

CREATE TABLE stock_difference (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    found_at     DATETIME(6)   NOT NULL,
    scope        VARCHAR(40)   NOT NULL,
    kind         VARCHAR(30)   NOT NULL,
    what         VARCHAR(300)  NOT NULL,
    expected     VARCHAR(100)  NULL,
    found        VARCHAR(100)  NULL,
    snapshot_id  BIGINT        NULL,
    status       VARCHAR(10)   NOT NULL,
    explained_by VARCHAR(100)  NULL,
    explanation  VARCHAR(300)  NULL,
    closed_at    DATETIME(6)   NULL,
    PRIMARY KEY (id),
    KEY idx_stock_difference_status (status, found_at)
);
