#!/usr/bin/env bash
set -eu
set -a
source .env
set +a
exec java -Xmx384m -XX:ActiveProcessorCount=2 -jar target/twitter-0.1-SNAPSHOT.jar
