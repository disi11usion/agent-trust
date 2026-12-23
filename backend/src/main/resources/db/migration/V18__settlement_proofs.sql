-- Detached denials have no corresponding event. They can never authorize a receipt.
CREATE TABLE settlement_conclusions (
    task_id uuid NOT NULL REFERENCES tasks(id),
    attempt_id uuid NOT NULL,
    request_id uuid NOT NULL,
    nonce uuid NOT NULL,
    conclusion_id uuid NOT NULL UNIQUE,
    query_body bytea NOT NULL CHECK(octet_length(query_body) BETWEEN 1 AND 32768),
    response bytea NOT NULL CHECK(octet_length(response) BETWEEN 1 AND 16384),
    event_id uuid,
    PRIMARY KEY(task_id,attempt_id,nonce),
    UNIQUE(task_id,request_id,conclusion_id),
    UNIQUE(task_id,event_id),
    FOREIGN KEY(task_id,request_id) REFERENCES execution_events(task_id,id),
    FOREIGN KEY(task_id,event_id) REFERENCES execution_events(task_id,id)
);

CREATE TABLE settlement_executions (
    task_id uuid NOT NULL,
    request_id uuid NOT NULL,
    conclusion_id uuid NOT NULL,
    execution_id uuid NOT NULL UNIQUE,
    event_id uuid NOT NULL,
    receipt bytea NOT NULL CHECK(octet_length(receipt) BETWEEN 1 AND 32768),
    response bytea NOT NULL CHECK(octet_length(response) BETWEEN 1 AND 16384),
    PRIMARY KEY(task_id,request_id),
    UNIQUE(task_id,event_id),
    FOREIGN KEY(task_id,request_id,conclusion_id)
        REFERENCES settlement_conclusions(task_id,request_id,conclusion_id),
    FOREIGN KEY(task_id,event_id) REFERENCES execution_events(task_id,id)
);

CREATE TABLE settlement_conflicts (
    task_id uuid NOT NULL,
    request_id uuid NOT NULL,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    receipt bytea NOT NULL CHECK(octet_length(receipt) BETWEEN 1 AND 32768),
    PRIMARY KEY(task_id,request_id),
    FOREIGN KEY(task_id,request_id) REFERENCES settlement_executions(task_id,request_id)
);
