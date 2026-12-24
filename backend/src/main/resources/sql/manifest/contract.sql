INSERT INTO agent_contracts (digest, agent_id, contract, first_body)
VALUES (:digest, :agent, decode(:contract, 'base64'), :raw)
ON CONFLICT DO NOTHING
