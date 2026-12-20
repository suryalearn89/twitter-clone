#!/usr/bin/env bash
set -euo pipefail
context=$(mktemp -d)
mkdir "$context/target"
cp Containerfile "$context/"
cp target/twitter-0.1-SNAPSHOT.jar "$context/target/"
podman build -t localhost/current-app:local -f "$context/Containerfile" "$context"
unlink "$context/target/twitter-0.1-SNAPSHOT.jar"
unlink "$context/Containerfile"
rmdir "$context/target" "$context"
podman volume exists current-stratus-private || { echo "Install the Stratus credential volume first" >&2; exit 1; }
podman compose -f compose.yaml -f compose.app.yaml -f compose.stratus.yaml up -d --force-recreate --no-deps app
