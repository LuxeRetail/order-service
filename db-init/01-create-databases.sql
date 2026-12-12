-- Runs only the first time the postgres data volume is initialised.
-- Database-per-service: the order-service owns its own logical database.
-- Mounted by infrastructure-service/compose.yaml; Flyway creates the tables afterward.
CREATE DATABASE orders;
