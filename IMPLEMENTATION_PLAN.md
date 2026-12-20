# Implementation roadmap

## Implementation phases

Implement the project incrementally:

Phase 1: Architecture, repository structure and Docker infrastructure.

Phase 2: Authentication, user profiles and MySQL sharding.

Phase 3: Tweet creation, Cassandra and social graph.

Phase 4: Kafka integration and hybrid timeline generation.

Phase 5: Likes, reposts, Redis counters and caching.

Phase 6: Elasticsearch and hashtag search.

Phase 7: Trending hashtags and hot-key handling.

Phase 8: Media uploads and notifications.

Phase 9: Frontend integration and end-to-end testing.

Phase 10: Monitoring, failure testing and performance optimization.

For each phase, define acceptance criteria, implement, run relevant tests, record commands and results in PROGRESS.md, and stop for approval. Phase 1 must establish the architecture, capacity estimates, schemas, API contracts and event contracts before feature implementation. Integrate a minimal usable UI as features mature; complete frontend integration in phase 9.

## Phase 1 acceptance gate

Review the design and estimates against requirements. Track all service and UI paths.
Require a clean Maven verify with JUnit checking topology, persistence, isolation and secrets.
Compose must reject missing credentials and validate with generated credentials.
Start all dependencies, wait for protocol health, restart and verify a persisted probe.
Record failures and leave the gate open until runtime checks pass and the user approves Phase 2.

## Later phase exit tests (proposed)

2. Race duplicate signups, recover interrupted activation and test logout and exact expiry.
3. Exercise ownership, edit conflicts, graph races and missing ancestors.
4. Replay CDC after crashes, test celebrity merge, seed boundaries, refollow and cascade recovery.
5. Race likes and rebuild counters after Redis loss.
6. Reindex during outages without reviving deleted content.
7. Compare skewed global rankings against a reference aggregation.
8. Reject forged uploads and reconnect offline notification recipients.
9. Run browser journeys including pagination, empty states and failures.
10. Measure peak load, inject dependency failures and restore backups.

## Approved sequential execution

User approved phases 2 and 3 despite unavailable MinIO (media only).
Phase 2 must pass live signup races, recovery, fixed expiry, revocation,
profile ownership/version checks and React build before Phase 3 starts.
Phase 3 must pass live Cassandra CRUD, stale edits, parent visibility,
graph idempotency and UI build. Leave CDC delivery and fanout for Phase 4.

## Approved architecture revision

User superseded independent application deployments with one Spring Boot
process serving React. Keep MySQL shards, Redis and Cassandra external.
Replace HTTP hops with method calls, retire split containers and rerun
JUnit, live concurrency and browser posting tests before Phase 4.

## Approved sequential phases 4 and 5

Keep one application. Gate Phase 4 on Kafka recovery, chronological home,
ten-post seed, celebrity merge, stale follow cleanup and cascades with live
API and Chrome coverage. Gate Phase 5 on concurrent idempotent reactions,
Redis loss/reconciliation, event reordering and live UI. Stop before Phase 6.

## Approved revision after Phase 5

Defer Phase 6 and Elasticsearch. Phase 7 requires independent extraction,
skew-safe ranking and live updates after edits/deletes. Phase 8 requires
private direct uploads, rejected invalid bytes, processed images/video and
durable real-time notification replay. Phase 9 requires responsive integrated
journeys across implemented features. Run builds, JUnit, live and browser tests
for each gate. Stop before Phase 10.

Phase 9 acceptance includes mobile and desktop login, profile editing, exact
handle lookup, follow, notification navigation, infinite paging, replies,
quotes, engagement, media, errors and logout. Search stays deferred.

## Phase 6 resumed by explicit approval

Verify people field exclusions, text and normalized tag matches, signed
pagination, deletion and replay fences, outage recovery, rebuild and Chrome.
Keep local storage active. Phase 10 remains out of scope.

## Authorized Stratus activation

Verify India signing, retain RustFS routing for existing objects, mount
credentials read-only, test browser uploads, processing and restart. No Phase 10.

## Owner paths

Add layout version with legacy default, write version 2 on new grants,
verify private owner-scoped staging and public-post cross-viewer reads,
retain original objects and routing, and test both storage backends.

## Stratus only

Retire the local adapter and service. Hide local attachment IDs without
editing posts or deleting media rows. Keep the unused volume for rollback.

## Configurable trend window

Verify one-hour and daily window boundaries, derived TTL, invalid settings,
unchanged response arrays and matching browser labels. Restore one hour.
