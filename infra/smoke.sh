#!/usr/bin/env bash
set -euo pipefail
runtime=${CONTAINER_RUNTIME:-docker}
stack() { "$runtime" compose --profile monitoring "$@"; }
stack up -d --wait --wait-timeout 360 "$@"
key="smoke:$(openssl rand -hex 12)"
stack exec -T redis redis-cli SET "$key" durable EX 600 | grep -qx OK
stack restart redis
stack up -d --wait --wait-timeout 120 "$@"
stack exec -T redis redis-cli GET "$key" | grep -qx durable
stack exec -T redis redis-cli DEL "$key" | grep -qx 1
