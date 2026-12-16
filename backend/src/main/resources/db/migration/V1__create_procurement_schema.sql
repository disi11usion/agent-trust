CREATE TABLE tasks (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id text NOT NULL CHECK (btrim(user_id) <> ''),
    original_request text NOT NULL CHECK (btrim(original_request) <> ''),
    status text NOT NULL DEFAULT 'CREATED' CHECK (status IN (
        'CREATED', 'PENDING_CONFIRMATION', 'AUTHORIZED', 'RUNNING', 'WAITING_APPROVAL',
        'COMPLETED', 'DENIED', 'FAILED', 'CANCELLED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id, user_id)
);

CREATE TABLE user_intents (
    task_id uuid NOT NULL REFERENCES tasks(id),
    version integer NOT NULL CHECK (version > 0),
    intent_type text NOT NULL CHECK (intent_type IN ('SEARCH_PRODUCT', 'PURCHASE_PRODUCT', 'UNRESOLVED')),
    product_category text NOT NULL CHECK (btrim(product_category) <> ''),
    max_budget_minor bigint CHECK (max_budget_minor > 0),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    max_quantity integer NOT NULL CHECK (max_quantity > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (task_id, version)
);

CREATE TABLE authorizations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL,
    user_id text NOT NULL,
    version integer NOT NULL CHECK (version > 0),
    intent_version integer NOT NULL,
    allowed_actions text[] NOT NULL,
    max_budget_minor bigint CHECK (max_budget_minor > 0),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    max_quantity integer NOT NULL CHECK (max_quantity > 0),
    max_executions integer NOT NULL DEFAULT 1 CHECK (max_executions = 1),
    confirmed_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL CHECK (expires_at > confirmed_at),
    revoked_at timestamptz CHECK (revoked_at >= confirmed_at),
    UNIQUE (task_id, version),
    FOREIGN KEY (task_id, user_id) REFERENCES tasks(id, user_id),
    FOREIGN KEY (task_id, intent_version) REFERENCES user_intents(task_id, version),
    CHECK (cardinality(allowed_actions) > 0 AND
           allowed_actions <@ ARRAY['SEARCH','COMPARE','CREATE_ORDER','PAY']),
    CHECK (NOT ('PAY' = ANY(allowed_actions)) OR
           (max_budget_minor IS NOT NULL AND 'CREATE_ORDER' = ANY(allowed_actions)))
);

CREATE TABLE delegations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL,
    authorization_version integer NOT NULL,
    parent_id uuid,
    agent_id text NOT NULL,
    effective_actions text[] NOT NULL,
    delegable_actions text[] NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (task_id, authorization_version, id),
    UNIQUE (task_id, authorization_version, id, agent_id),
    FOREIGN KEY (task_id, authorization_version) REFERENCES authorizations(task_id, version),
    FOREIGN KEY (task_id, authorization_version, parent_id)
        REFERENCES delegations(task_id, authorization_version, id),
    CHECK (parent_id IS DISTINCT FROM id)
);

CREATE TABLE execution_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL REFERENCES tasks(id),
    event_no bigint NOT NULL CHECK (event_no > 0),
    parent_event_id uuid,
    attempt_id uuid NOT NULL,
    trace_id text,
    span_id text,
    parent_span_id text,
    authorization_version integer,
    delegation_id uuid,
    agent_id text NOT NULL,
    event_type text NOT NULL,
    action text NOT NULL,
    input_summary jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(input_summary) = 'object'),
    output_summary jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(output_summary) = 'object'),
    status text NOT NULL,
    duration_ms bigint CHECK (duration_ms >= 0),
    error_code text,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (task_id, event_no),
    UNIQUE (task_id, id),
    UNIQUE (task_id, id, authorization_version),
    FOREIGN KEY (task_id, parent_event_id) REFERENCES execution_events(task_id, id),
    FOREIGN KEY (task_id, authorization_version) REFERENCES authorizations(task_id, version),
    FOREIGN KEY (task_id, authorization_version, delegation_id, agent_id)
        REFERENCES delegations(task_id, authorization_version, id, agent_id),
    CHECK (delegation_id IS NULL OR authorization_version IS NOT NULL),
    CHECK (parent_event_id IS DISTINCT FROM id)
);
CREATE INDEX execution_events_agent_time_idx ON execution_events (agent_id, occurred_at DESC);

CREATE TABLE orders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL,
    authorization_version integer NOT NULL,
    event_id uuid NOT NULL,
    product_id text NOT NULL,
    merchant_id text NOT NULL,
    quantity integer NOT NULL CHECK (quantity > 0),
    amount_minor bigint NOT NULL CHECK (amount_minor > 0),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (task_id, id, merchant_id, amount_minor, currency),
    UNIQUE (task_id, authorization_version),
    FOREIGN KEY (task_id, event_id, authorization_version)
        REFERENCES execution_events(task_id, id, authorization_version)
);

CREATE TABLE policy_decisions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL,
    event_id uuid NOT NULL,
    action text NOT NULL CHECK (action IN ('CREATE_ORDER','PAY')),
    decision text NOT NULL CHECK (decision IN ('ALLOW','DENY','REQUIRE_APPROVAL')),
    reason_code text NOT NULL,
    first_deviation_event_id uuid,
    rule_results jsonb NOT NULL CHECK (jsonb_typeof(rule_results) = 'array'),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (task_id, id, action, decision),
    FOREIGN KEY (task_id, event_id) REFERENCES execution_events(task_id, id),
    FOREIGN KEY (task_id, first_deviation_event_id) REFERENCES execution_events(task_id, id)
);
CREATE INDEX policy_decisions_task_idx ON policy_decisions (task_id, created_at);
CREATE INDEX policy_decisions_denied_idx ON policy_decisions (created_at DESC) WHERE decision = 'DENY';

-- The local ledger records successful effects only.
CREATE TABLE mock_payments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL UNIQUE,
    order_id uuid NOT NULL,
    decision_id uuid NOT NULL,
    action text NOT NULL DEFAULT 'PAY' CHECK (action = 'PAY'),
    decision text NOT NULL DEFAULT 'ALLOW' CHECK (decision = 'ALLOW'),
    idempotency_key text NOT NULL UNIQUE CHECK (btrim(idempotency_key) <> ''),
    merchant_id text NOT NULL,
    amount_minor bigint NOT NULL CHECK (amount_minor > 0),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    paid_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (task_id, order_id, merchant_id, amount_minor, currency)
        REFERENCES orders(task_id, id, merchant_id, amount_minor, currency),
    FOREIGN KEY (task_id, decision_id, action, decision)
        REFERENCES policy_decisions(task_id, id, action, decision)
);
