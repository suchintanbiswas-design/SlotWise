#!/bin/sh
set -eu

APP_USER="${DB_APP_USER:-slotwise_app}"
APP_PASSWORD="${DB_APP_PASSWORD:-slotwise_app_secret}"

psql -v ON_ERROR_STOP=1 \
  --username "${POSTGRES_USER}" \
  --dbname "${POSTGRES_DB}" \
  -v app_user="${APP_USER}" \
  -v app_password="${APP_PASSWORD}" <<'EOSQL'
SELECT format(
  'CREATE ROLE %I WITH NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT LOGIN PASSWORD %L',
  :'app_user',
  :'app_password'
)
WHERE NOT EXISTS (
  SELECT 1 FROM pg_roles WHERE rolname = :'app_user'
)\gexec

SELECT format('GRANT CONNECT ON DATABASE %I TO %I', current_database(), :'app_user')\gexec
EOSQL
