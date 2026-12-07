--liquibase formatted sql

--changeset policy-bff:001-create-policy-table
--comment: Policy table: the 14 business fields plus a technical optimistic-locking version (D16). Enums are VARCHAR + CHECK (D15). Portable SQL: no Postgres-only features.
CREATE TABLE policy (
    id                 UUID                     NOT NULL,
    policy_number      VARCHAR(10)              NOT NULL,
    policyholder_name  VARCHAR(200)             NOT NULL,
    line_of_business   VARCHAR(20)              NOT NULL,
    status             VARCHAR(20)              NOT NULL,
    premium_amount     NUMERIC(15, 2)           NOT NULL,
    currency           VARCHAR(3)               NOT NULL,
    effective_date     DATE                     NOT NULL,
    expiry_date        DATE                     NOT NULL,
    region             VARCHAR(20)              NOT NULL,
    underwriter        VARCHAR(100)             NOT NULL,
    flagged_for_review BOOLEAN                  DEFAULT FALSE NOT NULL,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    version            BIGINT                   DEFAULT 0 NOT NULL,
    CONSTRAINT pk_policy PRIMARY KEY (id),
    CONSTRAINT uq_policy_policy_number UNIQUE (policy_number),
    CONSTRAINT ck_policy_line_of_business CHECK (line_of_business IN ('PROPERTY', 'CASUALTY', 'A_AND_H', 'MARINE')),
    CONSTRAINT ck_policy_status CHECK (status IN ('ACTIVE', 'EXPIRED', 'PENDING', 'CANCELLED')),
    CONSTRAINT ck_policy_currency CHECK (currency IN ('USD', 'SGD', 'HKD', 'AUD', 'JPY', 'THB')),
    CONSTRAINT ck_policy_region CHECK (region IN ('SINGAPORE', 'HONG_KONG', 'AUSTRALIA', 'JAPAN', 'THAILAND', 'MALAYSIA', 'INDONESIA', 'PHILIPPINES')),
    CONSTRAINT ck_policy_premium_amount CHECK (premium_amount BETWEEN 1000 AND 5000000),
    CONSTRAINT ck_policy_dates CHECK (expiry_date > effective_date)
);
CREATE INDEX ix_policy_status ON policy (status);
CREATE INDEX ix_policy_line_of_business ON policy (line_of_business);
CREATE INDEX ix_policy_region ON policy (region);
CREATE INDEX ix_policy_effective_date ON policy (effective_date);
CREATE INDEX ix_policy_expiry_date ON policy (expiry_date);
CREATE INDEX ix_policy_flagged_for_review ON policy (flagged_for_review);
--rollback DROP TABLE policy;
