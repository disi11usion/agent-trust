ALTER TABLE tasks ADD COLUMN signed_head text;
ALTER TABLE authorizations DROP CONSTRAINT authorizations_actions_check,
 ADD CONSTRAINT authorization_actions CHECK(array_position(allowed_actions,NULL) IS NULL
 AND (domain_id='agent-trust-60' OR cardinality(allowed_actions)>0));
ALTER TABLE execution_events DROP CONSTRAINT signed_envelope,
 ADD COLUMN signed_reply bytea,
 ADD CONSTRAINT signed_envelope CHECK (
 (schema_version IS NULL AND event_hash IS NULL AND signature IS NULL)
 OR (schema_version IS NOT NULL AND schema_version IN (1,2,3,4) AND
 num_nonnulls(root_event_id, source_type, event_hash, history_hash, key_id, signature)=6
 AND event_hash ~ '^[0-9a-f]{64}$' AND history_hash ~ '^[0-9a-f]{64}$'
 AND (event_type='ROOT')=(id=root_event_id)
 AND (event_type='ROOT')=(parent_event_id IS NULL)
 AND (event_type='ROOT' AND authorization_version IS NULL OR
      event_type<>'ROOT' AND (authorization_version IS NOT NULL OR
      schema_version=4 AND event_type IN ('REQUEST','DECLARE')))));
DROP INDEX one_signed_root;
CREATE UNIQUE INDEX one_signed_root ON execution_events(task_id) WHERE schema_version IS NOT NULL AND event_type='ROOT';
ALTER TABLE evidence_messages DROP CONSTRAINT evidence_messages_kind_check,
 ADD CONSTRAINT evidence_messages_kind_check CHECK(kind IN ('call-intent','agent-result','call-ack','run-end','conclusion-request','execution-receipt'));
CREATE TABLE task_contracts(
 task_id uuid NOT NULL, authorization_version integer NOT NULL, agent_id text NOT NULL,digest text NOT NULL,
 PRIMARY KEY(task_id,authorization_version,agent_id),
 FOREIGN KEY(task_id,authorization_version) REFERENCES authorizations(task_id,version),
 FOREIGN KEY(agent_id,digest) REFERENCES agent_contracts(agent_id,digest));
CREATE TABLE task_declarations(
 task_id uuid NOT NULL, version integer NOT NULL CHECK(version>0),event_id uuid NOT NULL,
 raw_body bytea NOT NULL CHECK(octet_length(raw_body) BETWEEN 1 AND 32768),
 digest text NOT NULL CHECK(digest ~ '^[a-f0-9]{64}$'),
 PRIMARY KEY(task_id,version),UNIQUE(task_id,event_id),
 FOREIGN KEY(task_id,event_id) REFERENCES execution_events(task_id,id));
CREATE TABLE evidence_salts(
 task_id uuid NOT NULL,event_id uuid NOT NULL,field text NOT NULL,salt bytea NOT NULL CHECK(octet_length(salt)=32),
 PRIMARY KEY(task_id,event_id,field),FOREIGN KEY(task_id,event_id) REFERENCES execution_events(task_id,id));
ALTER TABLE procurement_mandates DROP CONSTRAINT procurement_mandates_authorization_version_check,
 ADD CONSTRAINT positive_version CHECK(authorization_version>0);
ALTER TABLE procurement_mandates DROP CONSTRAINT procurement_mandates_envelope_check,
 ADD CONSTRAINT bounded_mandate CHECK(octet_length(envelope) BETWEEN 1 AND 32768);
