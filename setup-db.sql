-- One-time database setup. Run as the postgres superuser:
--   psql -U postgres -f setup-db.sql
-- Flyway creates the tables and seed problems on the app's first start.
CREATE ROLE scaleit LOGIN PASSWORD 'scaleit';
CREATE DATABASE scaleit OWNER scaleit;
-- Integration tests (mvn verify) use their own database and wipe its attempt and job tables
-- before every test. They refuse to run against a database whose name doesn't end in _test.
CREATE DATABASE scaleit_test OWNER scaleit;
