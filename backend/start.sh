#!/usr/bin/env bash
set -euo pipefail

echo "Waiting for PostgreSQL and applying Alembic migrations..."
python -c "from app.database import wait_for_database; wait_for_database()"
alembic upgrade head

PORT_TO_USE="${PORT:-8000}"
exec uvicorn app.main:app --host 0.0.0.0 --port "${PORT_TO_USE}" --proxy-headers --forwarded-allow-ips="*"
