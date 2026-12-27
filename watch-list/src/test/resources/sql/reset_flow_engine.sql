-- SETUP-004 reproducible reset for flow engine tables.
-- Tables must already exist (apply the V1+V2 migrations before running this
-- script in any context). CASCADE handles the FK order between the flow
-- engine tables; RESTART IDENTITY resets the identity and bucket sequences.
TRUNCATE flow_step_execution, flow_attr, flow_instance, bucket_lock RESTART IDENTITY CASCADE;

INSERT INTO bucket_lock (bucket_id)
SELECT g
FROM generate_series(0, 15) AS g
WHERE NOT EXISTS (SELECT 1 FROM bucket_lock bl WHERE bl.bucket_id = g);
