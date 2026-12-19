-- "Refresh" on the Today page: read-only reading jobs for the connector (Month End, lorry stock, pre-sales lists), one at a time
CREATE TABLE read_task (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    kind          VARCHAR(20)  NOT NULL,
    for_date      DATE         NOT NULL,
    status        VARCHAR(10)  NOT NULL,
    requested_by  VARCHAR(100) NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    started_at    DATETIME(6)  NULL,
    finished_at   DATETIME(6)  NULL,
    note          VARCHAR(500) NULL,
    PRIMARY KEY (id),
    KEY idx_read_task_status (status, id),
    KEY idx_read_task_date (for_date, kind, id)
);
