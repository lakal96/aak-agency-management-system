-- Credit bills: every bill that an RD sales step confirmed as CREDIT in Connect Plus is captured here (from the reading that was saved),
-- so the office can follow up each shop's unpaid bills without touching the cash flow. Payments are recorded here first.
CREATE TABLE credit_bill (
    id                BIGINT         NOT NULL AUTO_INCREMENT,
    bill_no           VARCHAR(40)    NOT NULL,
    shop_name         VARCHAR(160)   NOT NULL,
    vehicle_code      VARCHAR(60)    NOT NULL,
    bill_date         DATE           NOT NULL,
    net_amount        DECIMAL(14,2)  NOT NULL,
    paid_amount       DECIMAL(14,2)  NOT NULL DEFAULT 0,
    status            VARCHAR(12)    NOT NULL,
    source_request_id BIGINT         NULL,
    captured_at       DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_credit_bill (vehicle_code, bill_date, bill_no),
    KEY idx_credit_bill_status (status, bill_date),
    KEY idx_credit_bill_shop (shop_name)
);
CREATE TABLE credit_bill_payment (
    id               BIGINT         NOT NULL AUTO_INCREMENT,
    credit_bill_id   BIGINT         NOT NULL,
    amount           DECIMAL(14,2)  NOT NULL,
    method           VARCHAR(10)    NOT NULL,
    cheque_no        VARCHAR(40)    NULL,
    cheque_date      DATE           NULL,
    received_on      DATE           NOT NULL,
    note             VARCHAR(300)   NULL,
    recorded_by      VARCHAR(100)   NOT NULL,
    recorded_at      DATETIME(6)    NOT NULL,
    reversed         BOOLEAN        NOT NULL DEFAULT FALSE,
    reversed_by      VARCHAR(100)   NULL,
    reversed_at      DATETIME(6)    NULL,
    reversal_note    VARCHAR(300)   NULL,
    cbl_entered_at   DATETIME(6)    NULL,
    PRIMARY KEY (id),
    KEY idx_cbp_bill (credit_bill_id),
    CONSTRAINT fk_cbp_bill FOREIGN KEY (credit_bill_id) REFERENCES credit_bill (id)
);
