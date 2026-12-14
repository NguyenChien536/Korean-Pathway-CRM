-- Run after Flyway on a fresh crm_dashboard_benchmark database.
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'crm_dashboard_benchmark' THEN
        RAISE EXCEPTION 'Use the dedicated crm_dashboard_benchmark database';
    END IF;
    IF EXISTS (SELECT 1 FROM persons WHERE full_name = 'Dashboard benchmark person') THEN
        RAISE EXCEPTION 'Benchmark dataset already exists';
    END IF;
END
$$;

WITH fixture AS MATERIALIZED (
    SELECT gen_random_uuid() AS id, n
    FROM generate_series(1, 100000) AS series(n)
), inserted_persons AS (
    INSERT INTO persons (id, full_name)
    SELECT id, 'Dashboard benchmark person' FROM fixture
    RETURNING id
)
INSERT INTO leads (person_id, pipeline_id, stage_id, status, created_at, converted_at, lost_reason)
SELECT f.id, p.id, s.id,
       CASE s.code WHEN 'WON' THEN 'CONVERTED' WHEN 'LOST' THEN 'LOST' ELSE 'OPEN' END,
       timestamp '2036-01-01' + make_interval(days => (f.n - 1) / 4000, secs => f.n % 4000),
       CASE WHEN s.code = 'WON' THEN timestamp '2036-01-27' END,
       CASE WHEN s.code = 'LOST' THEN 'Synthetic benchmark' END
FROM fixture f
JOIN inserted_persons ip ON ip.id = f.id
JOIN pipelines p ON p.code = 'LEAD_DEFAULT'
JOIN pipeline_stages s ON s.pipeline_id = p.id
    AND s.code = (ARRAY['NEW', 'CONTACTED', 'QUALIFIED', 'WON', 'LOST'])[1 + f.n % 5];

ANALYZE persons;
ANALYZE leads;
COMMIT;
