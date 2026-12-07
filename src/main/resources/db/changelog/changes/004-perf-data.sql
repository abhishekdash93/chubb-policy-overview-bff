--liquibase formatted sql

-- Load-test data only (D25). Postgres-specific (generate_series, setseed, arrays, gen_random_uuid).
-- Runs only when the `perf` context is active, e.g. LIQUIBASE_CONTEXTS=seed,perf on a fresh database.
-- Policy numbers POL-100000..POL-199999 never clash with the seed (POL-000001..POL-099999).

--changeset policy-bff:004-perf-data context:perf dbms:postgresql
--comment: ~100k generated policies with the seed's distribution rules, for the k6 p95 check (D25)
SELECT setseed(0.42);
WITH base AS (
    SELECT g,
           (ARRAY['SINGAPORE', 'HONG_KONG', 'AUSTRALIA', 'JAPAN', 'THAILAND', 'MALAYSIA', 'INDONESIA', 'PHILIPPINES'])[1 + (g % 8)] AS region,
           random() AS r_status,
           random() AS r_lob,
           random() AS r_currency,
           random() AS r_days,
           random() AS r_soon,
           random() AS r_premium,
           random() AS r_flag,
           random() AS r_holder,
           random() AS r_underwriter,
           random() AS r_lead
    FROM generate_series(1, 100000) AS g
), shaped AS (
    SELECT b.*,
           CASE WHEN r_status < 0.50 THEN 'ACTIVE'
                WHEN r_status < 0.72 THEN 'EXPIRED'
                WHEN r_status < 0.84 THEN 'PENDING'
                ELSE 'CANCELLED' END AS status,
           CASE WHEN r_lob < 0.30 THEN 'PROPERTY'
                WHEN r_lob < 0.60 THEN 'CASUALTY'
                WHEN r_lob < 0.85 THEN 'A_AND_H'
                ELSE 'MARINE' END AS line_of_business
    FROM base b
), dated AS (
    SELECT s.*,
           CASE s.status
               WHEN 'ACTIVE' THEN CASE WHEN r_soon < 0.15
                                       THEN CURRENT_DATE - (336 + floor(r_days * 29)::int)
                                       ELSE CURRENT_DATE - floor(r_days * 336)::int END
               WHEN 'EXPIRED' THEN CURRENT_DATE - (366 + floor(r_days * 730)::int)
               WHEN 'PENDING' THEN CURRENT_DATE + (1 + floor(r_days * 90)::int)
               ELSE CURRENT_DATE - floor(r_days * 1096)::int
           END AS effective_date
    FROM shaped s
), stamped AS (
    SELECT d.*,
           LEAST(CAST(d.effective_date - (7 + floor(r_lead * 39)::int) AS TIMESTAMP WITH TIME ZONE),
                 CURRENT_TIMESTAMP - INTERVAL '1 hour') AS created_at
    FROM dated d
)
INSERT INTO policy (id, policy_number, policyholder_name, line_of_business, status, premium_amount, currency,
                    effective_date, expiry_date, region, underwriter, flagged_for_review, created_at, updated_at)
SELECT gen_random_uuid(),
       'POL-' || CAST(99999 + g AS VARCHAR),
       (ARRAY['Tan Wei Ming', 'Chan Ka Ho', 'Oliver Smith', 'Haruto Sato', 'Somchai Srisuk', 'Nurul Aina binti Hassan',
              'Budi Santoso', 'Maria Cristina Dela Cruz', 'Straits Harbour Logistics Pte Ltd',
              'Victoria Harbour Trading Co., Ltd.', 'Southern Cross Agribusiness Pty Ltd',
              'Kansai Marine Transport Co., Ltd.', 'Siam Rubber Products Co., Ltd.', 'Klang Valley Plastics Sdn Bhd',
              'PT Nusantara Shipping Lines', 'Luzon Agri-Ventures Inc.'])[1 + floor(r_holder * 16)::int],
       line_of_business,
       status,
       LEAST(5000000, GREATEST(1000, round(CAST(exp(ln(1000) + r_premium * (ln(5000000) - ln(1000))) AS NUMERIC), 2))),
       CASE WHEN region IN ('MALAYSIA', 'INDONESIA', 'PHILIPPINES') OR r_currency < 0.10 THEN 'USD'
            WHEN region = 'SINGAPORE' THEN 'SGD'
            WHEN region = 'HONG_KONG' THEN 'HKD'
            WHEN region = 'AUSTRALIA' THEN 'AUD'
            WHEN region = 'JAPAN' THEN 'JPY'
            ELSE 'THB' END,
       effective_date,
       effective_date + 365,
       region,
       (ARRAY['Priya Nair', 'Daniel Ong', 'Grace Lam', 'Vincent Yip', 'Sarah Mitchell', 'James O''Connor', 'Kenji Mori',
              'Aiko Fujita', 'Natthaporn Chaiyasit', 'Krit Phongsri', 'Farah Aziz', 'Jason Teoh', 'Rizky Pratama',
              'Maya Sari', 'Carlo Mendoza', 'Liza Ramos'])[1 + floor(r_underwriter * 16)::int],
       r_flag < 0.05,
       created_at,
       created_at
FROM stamped;
ANALYZE policy;
--rollback DELETE FROM policy WHERE policy_number >= 'POL-100000';
