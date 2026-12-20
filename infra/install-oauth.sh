#!/usr/bin/env bash
set -euo pipefail
file=${1:?Provide the private OAuth file path}
test "$(stat -f %Lp "$file")" = 600
volume=current-stratus-private
podman volume exists "$volume" || podman volume create "$volume" >/dev/null
podman run --rm -i --pull=never --user 10001:10001 -v "$volume:/private:U" docker.io/library/eclipse-temurin:21-jre sh -ec '
  umask 077
  cat >/private/next
  for key in CLIENT_ID CLIENT_SECRET REFRESH_TOKEN; do grep -q "^STRATUS_$key=" /private/next; done
  mv /private/next /private/oauth.env
' < "$file"
podman run --rm -i --pull=never --user 10001:10001 -v "$volume:/private:ro" docker.io/library/eclipse-temurin:21-jre cmp -s /private/oauth.env - < "$file"
echo "Private volume verified"
