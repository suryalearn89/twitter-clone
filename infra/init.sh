#!/usr/bin/env bash
set -euo pipefail
umask 077
set -C
if [[ ! -e .env ]]; then
{
  for key in MYSQL_PASSWORD DASHBOARD_PASSWORD; do
    value=$(openssl rand -hex 16)
    printf '%s=%s\n' "$key" "$value"
  done
} > .env
fi
for key in JWT_SECRET CURSOR_SECRET; do
  if ! grep -q "^$key=" .env; then
    value=$(openssl rand -hex 32)
    printf '%s=%s\n' "$key" "$value" >> .env
  fi
done
