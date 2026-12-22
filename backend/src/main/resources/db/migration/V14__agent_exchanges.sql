-- Preserve the exact wire representation. A rejected envelope never becomes a quote.
CREATE TABLE agent_exchanges (
    task_id uuid NOT NULL,
    attempt_id uuid NOT NULL,
    ticket bytea NOT NULL CHECK (octet_length(ticket) BETWEEN 1 AND 16384),
    response bytea CHECK (octet_length(response) <= 16384),
    PRIMARY KEY (task_id, attempt_id),
    FOREIGN KEY (task_id, attempt_id) REFERENCES tool_dispatches(task_id, attempt_id)
);
