-- Intents and authorizations no longer name procurement columns. Each task records the domain whose
-- evidence profile signs it; a domain's scope limits live in a string-valued jsonb object, and the
-- procurement rules that V1 enforced become checks scoped to procurement rows. Existing rows are
-- backfilled to exactly the values they held, so signed AUTHORIZE snapshots still compare equal.

ALTER TABLE tasks ADD COLUMN domain_id text;
UPDATE tasks SET domain_id = 'procurement-v1';
ALTER TABLE tasks
    ALTER COLUMN domain_id SET NOT NULL,
    ADD CONSTRAINT tasks_domain_id_check CHECK (domain_id ~ '^[a-z][a-z0-9-]{0,62}$'),
    ADD CONSTRAINT tasks_id_domain_key UNIQUE (id, domain_id);

-- Intents ------------------------------------------------------------------------------------------

ALTER TABLE user_intents ADD COLUMN domain_id text, ADD COLUMN limits jsonb;
UPDATE user_intents i
SET domain_id = t.domain_id,
    limits = jsonb_strip_nulls(jsonb_build_object(
        'productCategory', i.product_category,
        'maxBudgetMinor', i.max_budget_minor::text,
        'currency', i.currency,
        'maxQuantity', i.max_quantity::text))
FROM tasks t WHERE t.id = i.task_id;

ALTER TABLE user_intents
    DROP CONSTRAINT user_intents_intent_type_check,
    DROP COLUMN product_category,
    DROP COLUMN max_budget_minor,
    DROP COLUMN currency,
    DROP COLUMN max_quantity,
    ALTER COLUMN domain_id SET NOT NULL,
    ALTER COLUMN limits SET NOT NULL,
    ADD FOREIGN KEY (task_id, domain_id) REFERENCES tasks(id, domain_id),
    ADD CONSTRAINT user_intents_type_check CHECK (intent_type ~ '^[A-Z][A-Z0-9_]{0,62}$'),
    ADD CONSTRAINT user_intents_limits_check CHECK (
        jsonb_typeof(limits) = 'object'
        AND NOT jsonb_path_exists(limits, '$.* ? (@.type() != "string")')),
    ADD CONSTRAINT user_intents_domain_key UNIQUE (task_id, version, domain_id),
    ADD CONSTRAINT procurement_intent CHECK (domain_id <> 'procurement-v1' OR (
        intent_type IN ('SEARCH_PRODUCT', 'PURCHASE_PRODUCT', 'UNRESOLVED')
        AND limits ?& ARRAY['productCategory', 'currency', 'maxQuantity']
        AND limits - ARRAY['productCategory', 'currency', 'maxQuantity', 'maxBudgetMinor'] = '{}'::jsonb
        AND btrim(limits ->> 'productCategory') <> ''
        AND limits ->> 'currency' ~ '^[A-Z]{3}$'
        AND limits ->> 'maxQuantity' ~ '^[1-9][0-9]{0,8}$'
        AND (NOT limits ? 'maxBudgetMinor' OR limits ->> 'maxBudgetMinor' ~ '^[1-9][0-9]{0,17}$')));

-- Authorizations -----------------------------------------------------------------------------------

ALTER TABLE authorizations ADD COLUMN domain_id text, ADD COLUMN limits jsonb;
UPDATE authorizations a
SET domain_id = i.domain_id,
    limits = jsonb_strip_nulls(jsonb_build_object(
        'productCategory', i.limits ->> 'productCategory',
        'maxBudgetMinor', a.max_budget_minor::text,
        'currency', a.currency,
        'maxQuantity', a.max_quantity::text))
FROM user_intents i WHERE i.task_id = a.task_id AND i.version = a.intent_version;

ALTER TABLE authorizations
    DROP CONSTRAINT authorizations_allowed_actions_check,
    DROP CONSTRAINT authorizations_check2,
    DROP COLUMN max_budget_minor,
    DROP COLUMN currency,
    DROP COLUMN max_quantity,
    ALTER COLUMN domain_id SET NOT NULL,
    ALTER COLUMN limits SET NOT NULL,
    ADD FOREIGN KEY (task_id, intent_version, domain_id) REFERENCES user_intents(task_id, version, domain_id),
    ADD CONSTRAINT authorizations_actions_check CHECK (
        cardinality(allowed_actions) > 0 AND array_position(allowed_actions, NULL) IS NULL),
    ADD CONSTRAINT authorizations_limits_check CHECK (
        jsonb_typeof(limits) = 'object'
        AND NOT jsonb_path_exists(limits, '$.* ? (@.type() != "string")')),
    ADD CONSTRAINT procurement_authorization CHECK (domain_id <> 'procurement-v1' OR (
        allowed_actions <@ ARRAY['SEARCH', 'COMPARE', 'CREATE_ORDER', 'PAY']
        AND limits ?& ARRAY['productCategory', 'currency', 'maxQuantity']
        AND limits - ARRAY['productCategory', 'currency', 'maxQuantity', 'maxBudgetMinor'] = '{}'::jsonb
        AND limits ->> 'currency' ~ '^[A-Z]{3}$'
        AND limits ->> 'maxQuantity' ~ '^[1-9][0-9]{0,8}$'
        AND (NOT limits ? 'maxBudgetMinor' OR limits ->> 'maxBudgetMinor' ~ '^[1-9][0-9]{0,17}$')
        AND (NOT 'PAY' = ANY(allowed_actions)
             OR (limits ? 'maxBudgetMinor' AND 'CREATE_ORDER' = ANY(allowed_actions)))));

-- Gateway decisions --------------------------------------------------------------------------------

-- Any domain's side-effect action can be ruled on; the ledger tables keep their own action checks.
ALTER TABLE policy_decisions
    DROP CONSTRAINT policy_decisions_action_check,
    ADD CONSTRAINT policy_decisions_action_check CHECK (action ~ '^[A-Z][A-Z0-9_]{0,62}$');
