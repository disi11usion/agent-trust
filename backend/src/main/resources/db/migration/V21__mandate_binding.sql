-- Transitional updatable projection, removed when the backing table is renamed.
CREATE VIEW task_mandates AS SELECT task_id,authorization_version,event_id,mandate_id,envelope,
 payment_request_id AS request_id FROM procurement_mandates;
