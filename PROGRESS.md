# Project progress

Status: Phase 6 implemented after Phases 7–9. Local app verified.

Next: Await approval. Phase 10 not started.

## Phase checklist

- [ ] Phase 1: Architecture, repository structure and Docker infrastructure.
- [x] Phase 2: Authentication, user profiles and MySQL sharding.
- [x] Phase 3: Tweet creation, Cassandra and social graph.
- [x] Phase 4: Kafka integration and hybrid timeline generation.
- [x] Phase 5: Likes, reposts, Redis counters and caching.
- [x] Phase 6: Elasticsearch and hashtag search.
- [x] Phase 7: Trending hashtags and hot-key handling.
- [x] Phase 8: Media uploads and notifications.
- [x] Phase 9: Frontend integration and end-to-end testing.
- [ ] Phase 10: Monitoring, failure testing and performance optimization.

## Session handoff

- One app on http://127.0.0.1:8080, HTTP 200, /health ok, eight healthy
  Podman dependencies. Phase 1 original full smoke with MinIO was blocked.
  Local RustFS now works. Monitoring remains optional.
- Phases 2–5 passed earlier live tests including Kafka and Redis outages,
  refollow races, cascade and count repair. RF1, version polling and scans
  are local tradeoffs. Native CDC is disabled.
- Phase 7 passed React, Maven (17), trends.mjs and browser.mjs.
- Phase 8 passed React, Maven (19), media.mjs, notifications.mjs,
  media-browser.mjs and browser.mjs. Empty 202 handling fixed in test client.
- Phase 9 passed npm run build, mvn -o clean verify (21), infra/deploy.sh,
  frontend/journey.mjs, browser.mjs, media-browser.mjs, infra/media.mjs,
  notifications.mjs, trends.mjs and live.mjs --social. Tested Chrome at
  1366, 390 and 360 pixels, including real uploads and infinite scrolling.
- India Development GET and PUT signing verified offline. Optional overlay
  parses with placeholders. No cloud changes or hosted uploads. No malware
  scanner. See README for settings and limits. Existing local storage active.
- Phase 6 passed npm run build, mvn -o clean verify (24 tests), then mvn -o
  verify after adding generation cutover. infra/search.mjs --outage passed
  the interruption and recovery test before adding the rebuild check.
  Final infra/search.mjs, frontend/search-browser.mjs, frontend/journey.mjs
  and infra/live.mjs --social passed. Generation 2 active, zero pending,
  lag 0 across six partitions. UI 200 and RustFS active. No Phase 10 work.
- Stratus India Development activated for new uploads. Existing RustFS
  image/video reads verified after migration and restart. React build and
  mvn -o clean verify passed (25 tests). frontend/stratus-browser.mjs passed
  two private direct PUTs, playback, ownership and thumbnail checks.
  infra/stratus-restart.mjs passed fresh OAuth reads and forged-image rejection.
  Read-only credential volume verified. Temporary duplicate removed. Rotate
  pasted credentials. Development fixtures remain. No Phase 10 changes.
- Owner paths deployed. mvn -o verify passed 28 tests. infra/legacy-media.mjs
  read old RustFS and Stratus media and thumbnails. frontend/stratus-browser.mjs
  verified two HTTP 200 PUTs, owner paths, unauthorized access rejection,
  post-publication cross-viewer reads and playback. No object migration or
  lifecycle changes. Test posts and attachments remain in development.
- Stratus-only runtime deployed. RustFS container removed, named volume
  detached and retained. Old local posts render without attachments.
  Incremental build hit a Spring parameter binding error. Clean Maven
  verify passed 28 tests. legacy-media.mjs, legacy-post.mjs and
  stratus-browser.mjs passed after clean deployment, including two direct
  PUTs, existing hosted reads and video playback. UI 200, seven healthy
  dependencies. No database records or hosted files removed.
- Configurable trend duration passed npm run build and mvn -o clean verify
  (29 tests). frontend/window-browser.mjs 24 and 1 verified Chrome labels,
  array responses, headers and Redis TTLs (86698 and 3898 seconds remaining).
  Restored packaged 1h, no override, Stratus active, health ok and UI 200.
