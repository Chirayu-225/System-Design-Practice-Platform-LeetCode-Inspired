-- One-time database setup. Run as the postgres superuser:
--   psql -U postgres -f setup-db.sql
-- Flyway creates the tables and seed problems on the app's first start.
CREATE ROLE scaleit LOGIN PASSWORD 'scaleit';
CREATE DATABASE scaleit OWNER scaleit;
