--liquibase formatted sql

--changeset policy-bff:003-create-processed-event
--comment: Consumed event IDs for the idempotent status-change consumer (A9, D11). The row is inserted first, in the same transaction as the status update; a primary-key clash means another consumer already handled the event. Retention idea: 30 days, cleanup job not built (NOTES). Portable SQL.
CREATE TABLE processed_event (
    event_id     UUID                     NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
);
--rollback DROP TABLE processed_event;
