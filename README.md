# Twitter project

One Spring Boot application serves React and the API at http://127.0.0.1:8080. Use the Podman instructions below. New uploads on this deployment use Stratus India Development. Old local attachments are hidden.
Read [requirements](REQUIREMENTS.md), [architecture](ARCHITECTURE.md),
[schemas](DATABASE_DESIGN.md), [REST](API_CONTRACTS.md), [events](EVENT_SCHEMAS.md),
[decisions](TRADEOFFS.md), [roadmap](IMPLEMENTATION_PLAN.md) and [status](PROGRESS.md).

## Local verification

Use JDK 21+ and Maven 3.9. Run `mvn clean verify` for static infrastructure tests.
For runtime checks use Docker Compose v2.24+, OpenSSL and Bash. Budget an
estimated 4 CPUs, 10 GiB Docker RAM and 25 GiB free disk. Run from repo root.

```sh
bash infra/init.sh
docker compose --profile monitoring config --quiet
bash infra/smoke.sh
docker compose --profile monitoring ps
docker compose --profile monitoring down
```

Smoke starts the full stack and restarts Redis. Run on an idle development stack.
Named volumes persist on shutdown. Keep .env private and paired with initialized
volumes. Changing it alone cannot rotate database passwords. Port mappings are
in compose.yaml. Kafka uses localhost:9092 externally and kafka:29092 internally.
Omit monitoring for lighter startup with `docker compose up -d --wait`.
Local plaintext listeners and unauthenticated search are for trusted machines only.

## Podman on macOS

Put Podman and a Docker Compose v2 provider on PATH. If using a standalone
Compose executable, export PODMAN_COMPOSE_PROVIDER with its absolute path.
Start the machine if stopped. Check both host disk and VM resources.

```sh
podman machine list
podman machine start
podman machine ssh 'df -h /var && free -h'
podman compose version
bash infra/init.sh
podman compose --profile monitoring config --quiet
CONTAINER_RUNTIME=podman bash infra/smoke.sh
podman compose --profile monitoring ps
```

Use `podman compose --profile monitoring stop` to stop this project's containers
without deleting data. Grafana uses admin and DASHBOARD_PASSWORD from .env.

### Verified infrastructure subset

The registry uses 13306 because 3306 was occupied. Shards use 3307 and 3308.
Grafana provisions Prometheus inside the container to avoid macOS mount permissions.
The following check includes Redis and restarts it. Omit service arguments only
when all images are accessible.

```sh
export PATH="/opt/homebrew/bin:$PATH"
export PODMAN_COMPOSE_PROVIDER="/path/to/docker-compose"
CONTAINER_RUNTIME=podman bash infra/smoke.sh registry shard0 shard1 redis kafka grafana prometheus cassandra search
```

Replace
it with your Compose v2 executable if needed. If the VM exits with its launching
session, run podman machine start in a terminal before repeating the check.

## Single application deployment

Use Node 24, Maven 3.9, JDK 21+ and Podman with the Compose provider above.
The app needs only the registry, two shards, Cassandra, Kafka, Elasticsearch and Redis. To start
a fresh environment after starting Podman and setting the provider, run

```sh
bash infra/init.sh
podman compose up -d --wait --wait-timeout 360 registry shard0 shard1 redis cassandra kafka search
(cd frontend && npm ci && npm run build)
mvn clean verify
bash infra/deploy.sh
```

The deploy script replaces only the app container. It uses a temporary
build context containing the jar and Containerfile. Wait for Started App
before testing. The four former role containers can appear as stopped orphans
following migration. They are unused. Do not remove database volumes.

```sh
podman logs --tail 15 twitter-local-app-1
curl -fsS http://127.0.0.1:8080/health
node infra/live.mjs --social
node frontend/browser.mjs
```

The live suite requires Podman on PATH and creates test accounts, simulates
expiry and interrupted activation for these accounts, then exercises graph
and tweet operations. The browser test uses installed Google Chrome with
an isolated temporary profile. Test data stays in the local stores.

Register a 3–30 character ASCII username (letters, digits, underscores)
and a 10–128 character password. Edit your profile, publish a post or look up
another exact username to follow, reply or quote. Use Load more for paging.
Elasticsearch search is available in the Search form.

Stop just the app with `podman stop twitter-local-app-1` and resume with
`podman start twitter-local-app-1`. For host debugging after stopping that
container, `bash infra/run.sh` runs the same jar on loopback.

## Phase 4 timeline checks

Kafka is required in addition to the datastores. Use the Compose provider
above and include kafka when starting the infrastructure. Home merges your
posts with followed authors. Click Home to refresh asynchronous delivery.
The local celebrity threshold defaults to three followers for demonstration.
Set CELEBRITY_THRESHOLD before deploying to change promotion for new authors.

```sh
node infra/timeline.mjs
podman exec twitter-local-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:29092 --describe --group current.timeline.v1
```

The timeline test assumes the local threshold of three. On an idle local
stack, `node infra/timeline.mjs --outage` also stops and restores the project
broker and restarts the app. Expect a consumer rebalance during recovery.

## Phase 5 engagement checks

Select Like or Repost under a post. Select Unlike or Undo repost to clear it.
Your state is read directly from Cassandra. Totals and repost timeline entries
update asynchronously. Refresh Home to reload candidates.

```sh
node infra/engagement.mjs
podman exec twitter-local-kafka-1 /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:29092 --describe --group current.engagement.v1
```

On an idle development stack use `node infra/engagement.mjs --outage` to
also stop and restore project Redis. The script creates its own test post
and deletes only the generated counter keys for that post. It waits for
a durable retry and physical reconstruction of actor stripes.
All test accounts and canonical rows remain in the development databases.

## Trending

Set `twitter.trends.window=1h` in `src/main/resources/application.properties`.
Use `24h` or `1d` for a day. Acceptable durations are exact multiples of
five minutes from 5m to 24h inclusive. Invalid settings stop startup. The
window includes the current partial five-minute bucket, so the oldest
included post can be up to five minutes newer than the nominal cutoff.
Redis expiry equals the configured duration plus five minutes.

After editing the packaged file run `mvn clean verify && bash infra/deploy.sh`
with the React bundle built. To override without rebuilding, set
`TWITTER_TRENDS_WINDOW=24h` in the project .env and recreate only the app:

```sh
podman compose -f compose.yaml -f compose.app.yaml -f compose.stratus.yaml up -d --force-recreate --no-deps app
```

Remove the override and repeat the command to restore the packaged default.
Restarting an existing container alone does not update its environment.
Refresh the browser to see the label or wait for the next trend refresh.
Use `node frontend/window-browser.mjs 1` or `node frontend/window-browser.mjs 24`
against the corresponding live deployment to verify API, label and expiry.

Use hashtags in posts. The sidebar refreshes every eight seconds. Run
`node infra/trends.mjs` for the Redis and HTTP checks. Search is deferred.

## Phase 8 media and inbox

Stratus is the only active media provider. Local-only attachments are
omitted from posts. Their database rows and detached twitter-local_rustfs
volume are preserved for rollback. No migration or deletion is performed.
The bundled worker uses FFmpeg. For a host JVM install ffmpeg on PATH and
use the same environment. A post supports one PNG or JPEG up to 8 MiB or
one MP4 up to 32 MiB. Video output is capped at 60 seconds. The worker
re-encodes images as JPEG and creates a thumbnail. Grants last five minutes.
### Stratus India Development (active)

The deployed app signs only for the configured private bucket in Development. OAuth refresh
uses https://accounts.zoho.in/oauth/v2/token with no redirects. The client
uses ZohoCatalyst.buckets.objects.READ and ZohoCatalyst.buckets.objects.CREATE.
After running infra/init.sh, set STRATUS_PROJECT_API to the India project
root (https://api.catalyst.zoho.in/baas/v1/project/PROJECT_ID),
STRATUS_BUCKET to the private bucket name and optionally STRATUS_ORG_ID
in the ignored .env file. Keep it private. Never commit OAuth material.
Browser uploads use short-lived grants to the development object host.
Allow http://127.0.0.1:8080 in bucket CORS. Keep public access off.

The application reads a mode-600 credential file from a read-only external
Podman volume named current-stratus-private. This is filesystem protection,
not encryption. Protect VM backups and restrict Podman access. Never commit
secrets. An access token is cached in memory and renewed before expiry or
once after a 401. For rotation, prepare a private mode-600 file outside the
repository containing plain unquoted KEY=value lines for STRATUS_CLIENT_ID,
STRATUS_CLIENT_SECRET and STRATUS_REFRESH_TOKEN. Do not put values in command
arguments, shell history or chat. Run the following with a private file path.

```sh
bash infra/install-oauth.sh /path/to/private/oauth.env
podman restart twitter-local-app-1
```

On a fresh machine, install the credentials before running infra/deploy.sh.
The script requires the credential volume and hosted overlay. Never remove this volume to rotate credentials.
An existing hosted attachment requires hosted credentials for new read grants.

Hosted verification writes real development objects. Only run these tests
with authorization. frontend/stratus-browser.mjs uses a PNG and MP4 in
target/fixture.png and target/fixture.mp4, publishes two posts and checks
private access, attachment authorization and video playback. Immediately
afterwards infra/stratus-restart.mjs restarts the app and tests reads and
invalid bytes. Generate the test fixtures first with node infra/media.mjs.
Staging expiry requires a bucket lifecycle rule. The app has no cloud delete
scope and does not change lifecycle settings.

## Phase 9 browser journeys

The desktop layout keeps account controls and recent trends beside the feed.
On mobile, Trends jumps to the sidebar below the feed. Use My posts to see
followers and following. Find resolves an exact username only. Signed cursors
drive infinite scrolling with a manual Load more fallback. Notifications opens
the inbox. Choose a notice to open the corresponding conversation or profile.

```sh
node frontend/journey.mjs
node frontend/browser.mjs
node frontend/legacy-post.mjs
node infra/notifications.mjs
node infra/trends.mjs
node infra/live.mjs --social
```

The Chrome scripts use isolated profiles with local test accounts. The media
script creates target/fixture.png using FFmpeg inside the application image.
Run it after each clean build before the media browser check.

## Phase 6 search

Start Elasticsearch with `podman start twitter-local-search-1` or include
search in the infrastructure Compose up command. Application startup does
not depend on its health. Choose Posts, People or Hashtag, enter a query and
press Search. Find still resolves an exact handle directly. Results may take
several seconds to arrive after a write. Search returns 503 if unavailable.

```sh
node infra/search.mjs
node frontend/search-browser.mjs
```

The API suite creates isolated accounts and requests a complete rebuild.
On an idle local stack use `node infra/search.mjs --outage` to additionally
stop and restore only Elasticsearch. Trigger a rebuild separately with

```sh
podman exec twitter-local-registry-1 sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot registry -e "UPDATE search_state SET rebuild=true WHERE id=1"'
```

The worker builds the next current-search-vN index from published events,
refreshes it and switches search_state.generation after successful bulk
writes. Existing generations remain on disk. The queue catches concurrent
writes. Use `SELECT generation,rebuild FROM search_state;` in registry to
check completion. Do not remove the retained event history.


### Media object paths

New grants use users/{owner-id}/staging/{media-id}. The worker writes
users/{owner-id}/ready/{media-id} and users/{owner-id}/thumb/{media-id}.
Prefixes are logical. No empty folders or bucket listing permission are
needed. Signed URLs authorize one object. Existing records retain the
legacy staging/, ready/ and thumb/ paths even if processing is unfinished.

For lifecycle cleanup retain the legacy staging/ rule. For new uploads,
use an exact per-owner users/{owner-id}/staging/ prefix or, only if the
provider supports it, a path filter matching just the staging segment.
The keys end in media IDs, so a suffix-only rule cannot isolate staging.
Never expire users/ as a whole. Allow enough time for upload, worker retries
and outage recovery. No bucket lifecycle settings were changed.

Run node infra/legacy-media.mjs against the existing published test fixtures
to check hidden local attachments and existing hosted reads. The authorized frontend/stratus-browser.mjs test
writes real private fixtures and checks every owner path across two accounts.
