#!/usr/bin/env sh
# Creates .env from .env.example with fresh random secrets. Refuses to overwrite an existing .env.
set -e
cd "$(dirname "$0")/.."
[ -f .env ] && { echo ".env already exists; delete it first if you want new secrets." >&2; exit 1; }
rnd() { head -c 48 /dev/urandom | base64 | tr -d '\n/+=' | cut -c1-48; }
sed -e "s|^JWT_SECRET=.*|JWT_SECRET=$(rnd)|" \
    -e "s|^DATA_ENCRYPTION_KEY=.*|DATA_ENCRYPTION_KEY=$(rnd)|" \
    -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(rnd | cut -c1-24)|" \
    -e "s|^GRAFANA_ADMIN_PASSWORD=.*|GRAFANA_ADMIN_PASSWORD=$(rnd | cut -c1-24)|" \
    .env.example > .env
echo "Wrote .env with new random secrets. Never commit it."
