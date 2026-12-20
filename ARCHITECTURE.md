# Architecture specification

## Technology stack

- Backend: Java 21, Spring Boot
- Frontend: React, TypeScript
- User database: MySQL
- Distributed database: Apache Cassandra
- Cache: Redis
- Message broker: Apache Kafka
- Search engine: Elasticsearch
- Change Data Capture: CDC connectors appropriate to each database
- Media storage: Zoho Catalyst Stratus only
- Routing: Spring MVC
- Load balancer: Nginx
- Build tool: Maven
- Deployment: Docker and Docker Compose
- Monitoring: Prometheus and Grafana
- Testing: JUnit, Mockito and Testcontainers

## Modular application

One Spring Boot process serves the React bundle and all REST endpoints on
8080. The Auth filter verifies JWT and database session state and provides
the viewer as a server-owned request attribute. Auth directly calls Users
for profile provisioning and updates. Graph and Tweets check account placement
through Auth. Store shares one Cassandra session. No application-to-application
HTTP, internal credentials or independent feature deployments are required.

Timeline and engagement run in process. Trends, notifications and media also run in process. Search runs via a dedicated Kafka group. Internal Kafka workers handle asynchronous projections.
Scale by replicating the whole application behind a load balancer if needed.

## User module and MySQL sharding

Use MySQL for user profiles and account information.

Implement:

- Unique user IDs
- Username and email uniqueness
- Database indexes
- Global username and email lookup tables
- User database sharding
- Shard routing using user IDs and shard metadata
- Connection pooling using HikariCP
- Redis caching for frequently accessed profiles
- Cache invalidation after profile updates

Handle concurrent registration requests and partial failures across the uniqueness registry and user shards.

## Tweet storage using Cassandra

Use Cassandra as the source of truth for tweets.

Design query-specific tables for:

- Tweets by tweet ID
- Tweets by user ID
- Replies by conversation ID
- User timelines
- Followers and following
- Likes and reposts

Use appropriate partition keys, clustering columns and time bucketing.

Prevent unbounded partitions and hot partitions.

Support cursor-based pagination instead of offset-based pagination.

Document how denormalized tables remain consistent.

## Timeline generation

Implement a hybrid fan-out architecture.

For normal users:

- Use fan-out on write.
- Publish tweet creation events to Kafka.
- Asynchronously distribute tweet IDs to follower timelines.

For celebrity users:

- Use fan-out on read.
- Retrieve recent celebrity tweets when followers request their timelines.
- Merge celebrity tweets with precomputed timelines.

Use Redis sorted sets to cache recent timeline entries.

Use Cassandra for persistent timeline storage.

Support configurable celebrity thresholds and chronological ordering.

## Kafka and event-driven architecture

Implement Kafka topics for:

- User updates
- Follow and unfollow events
- Tweet creation, updates and deletion
- Like and unlike events
- Repost events
- Notification events

Use CDC or transactional outbox patterns where appropriate to avoid unreliable database and Kafka dual writes.

Each event should contain:

- Unique event ID
- Event type
- Entity ID
- Entity version where applicable
- Event timestamp
- Payload
- Schema version

Implement:

- Independent consumer groups
- Appropriate partition keys
- Manual offset commits
- Idempotent consumers
- Exponential backoff
- Retry topics or durable retry storage
- Dead-letter topics
- Consumer lag monitoring
- Event replay
- Out-of-order event handling

Do not claim exactly-once processing unless it is actually guaranteed across the relevant systems.

## Engagement counters

Store individual likes and reposts in Cassandra.

Ensure a user cannot like the same tweet multiple times.

Maintain aggregated engagement counters in Redis.

Update counters asynchronously using Kafka events.

Implement atomic deduplication and counter updates using Redis Lua scripts or another reliable mechanism.

Handle:

- Duplicate events
- Consumer crashes
- Unlike operations
- Out-of-order events
- Celebrity tweet hot keys
- Counter sharding
- Batch aggregation
- Counter reconciliation with Cassandra

## Elasticsearch integration

Use Elasticsearch for full-text tweet search and hashtag search.

Index:

- Tweet ID
- User ID
- Tweet content
- Hashtags
- Creation timestamp
- Entity version

Use analyzed text fields for full-text search and keyword fields for exact hashtag matching.

Synchronize Cassandra changes with Elasticsearch asynchronously through Kafka.

Implement external versioning to prevent older events from overwriting newer documents.

Handle tweet deletion, stale event replay, Elasticsearch downtime and index rebuilding.

## Hashtags and trending topics

Extract and normalize hashtags from tweet content.

Store hashtags with tweets in Cassandra and index them in Elasticsearch.

Use Redis sorted sets to calculate trending hashtags.

Implement:

- Five-minute time buckets
- Configurable rolling window (default one hour)
- TTL-based bucket expiration
- Batch counter increments
- Counter sharding across Redis nodes
- Global hashtag count aggregation
- Top-10 ranking using a min-heap
- Periodic leaderboard refresh

Aggregate counts across shards before selecting the global top 10.

Do not simply merge the local top 10 from each shard.

Support Kafka Streams or Apache Flink as an optional future optimization.

## Media storage

Use S3-compatible object storage.

Implement:

- Pre-signed upload URLs
- Direct client-to-object-storage uploads
- File size and type validation
- Media ownership validation
- Image thumbnail generation
- Asynchronous video processing
- Media metadata storage
- CDN-compatible media delivery

Do not route large media files through application servers.

## Notification system

Generate notifications asynchronously using Kafka.

Support notifications for:

- Likes
- Replies
- Reposts
- New followers

Persist notifications and maintain unread counts.

Use WebSocket or Server-Sent Events for real-time delivery.

Handle offline users, reconnections and duplicate notification events.

## Design verification

Before implementation, document concrete schemas, API and event contracts, consistency guarantees and failure recovery. Validate CDC support for the chosen Cassandra version; do not assume a connector exists. Keep Redis atomic operations within a single cluster slot. Treat trending scans over mutable buckets as approximate unless snapshot consistency and deduplication are established. Document local resource requirements and distinguish local demonstrations from production guarantees.

## Deployment and request flow

Local Compose runs a registry and two MySQL shards, one Cassandra node, Redis,
single KRaft broker and Elasticsearch. Monitoring is optional. All ports
bind to loopback. One application container publishes the UI and API.

Production proposal: React → Nginx TLS and round robin → replicated application
instances. The application applies per-IP and per-user token buckets,
validates issuer, audience, signature and expiry and checks session state with
Auth on every request. Use TLS internally, managed secrets, Argon2id, secure
HttpOnly SameSite cookies, CSRF tokens and owner checks at each write.
Auth reads the primary and fails closed. Logout commits revocation before success.
Bound pool sizes by DB connection budget divided across replicas. Use 1 s
downstream deadlines, circuit breakers and one jittered retry for safe reads.
Bypass failed caches with bounded concurrency. Search returns 503 during outages.

Use three zones, MySQL primary with synchronous quorum replication and fenced
failover, Cassandra RF3 and local quorum, Kafka RF3/min ISR2, Redis Cluster
with replicas and replicated search shards. Restore snapshots plus binlogs or
commit logs in isolation, verify versions, replay projections and warm Redis.
Monitor latency, errors, pool saturation, hit ratio, CDC disk and Kafka lag.
Proposed targets at peak are 99.9% monthly API availability, p95 profile reads
under 150 ms, home under 400 ms and p95 projection delay under 5 s.

## Capacity model (decimal units, illustrative only)

Given 100M accounts, 1B tweets and 10k/100 profile reads/writes per second.
Assume 10M daily users and peak 5× mean. Per active user per day assume
20 home pages, 2 tweets, 10 reactions, 3 searches and 1 graph change.
Divide daily totals by 86400 for average requests/s.

|Operation|Average/s|Peak/s rounded up|
|---|---:|---:|
|Home|2315|11575|
|Publish|231|1158|
|React|1157|5788|
|Search|347|1737|
|Graph|116|579|

At 20 × 1 KB per page peak home egress is about 232 MB/s excluding media.
90% ordinary posts × 200 followers implies 208k peak timeline inserts/s.
At 1 KB/event, 150M daily mutations excluding profiles generate 150 GB/day
or 3.15 TB for seven days at RF3 before derived events and compression.
2 KB/profile costs 200 GB. 1 KB/tweet costs 1 TB plus 3 × 64 B index rows
per tweet (192 GB). 200 follows/account × 2 directions × 48 B costs 1.92 TB.
Seven days of home IDs at 3.6B/day × 32 B costs 806 GB. Multiply database
figures by three for replication before overhead. 10% media at 2 MB each
adds 200 TB for 1B posts and 4 TB/day. At this rate 1B tweets span 50 days.
Benchmark skew, compaction, retention and headroom before sizing hardware.

## Read and worker algorithms

Follow creates a new edge generation with a server ordering watermark.
Seed up to ten newest visible IDs at or before it. Store the seed IDs for
celebrity filtering too. Replay the gap after the watermark from author history
to cover delayed reverse edges. CDC drives ordinary delivery. Above a proposed
100k followers merge author reads using the same boundary. During transitions
overlap both paths and deduplicate by ID. Sort by creation time then ID.
Batch check current authoritative edge and generation before returning cached
or stored candidates. Unfollow invalidates membership synchronously. Cleanup
targets only (viewer, author, old generation), including cached entries.
Use generation-specific keys so late retries cannot erase new deliveries.

Hydrate all surfaces including search against canonical tweet and ancestor
state. Suppress missing or deleted chains and fail closed on uncertain reads.
On delete persist a versioned tombstone. Consumer upserts a durable job before
committing offset. Workers lease jobs, page original-ID indexes in batches of
100, tombstone each child, enqueue descendants and remove author, conversation,
delivery and cache rows before checkpointing. Resume expired leases idempotently.
Register reverse references before exposing children and recheck ancestors
after writes. Late projection writers recheck deletion and enqueue repair
even after job completion. Periodic reconciliation catches orphan writes.

Media module issues short-lived write grants for random private staging keys.
The Stratus adapter signs uploads and reads.
Validate owner, size, decoded format and malware scan on an immutable snapshot
before publishing a separate private ready object. Serve signed reads only.
Verify hosted grant constraints and overwrite behavior before deployment.

## Local deployment

Browser → 127.0.0.1:8080 → app → registry, shard0, shard1, Redis, Kafka, Elasticsearch and Cassandra
via private Compose DNS. The host launcher instead uses loopback database ports.
A required X-CSRF header and SameSite Strict protect local mutations.
Loopback HTTP cookies omit Secure. Use TLS and Secure cookies before hosting.
Cassandra 4.1.12 was observed with cdc_enabled false. Local CRUD uses RF1
and synchronous canonical reads. Verify CDC crash replay and disk-full
behavior before enabling the event path.

## Phase 4 local change capture

Use version polling of retained Cassandra state instead of a native commit-log
connector. Every post, graph edge and tombstone remains enumerable after a
crash. A poller snapshots changed versions into a unique durable MySQL outbox.
Only a Kafka acknowledgement marks a row published. Separate consumers persist
jobs before committing offsets. A single application worker repeatedly drains
bounded batches. Projection semantics are latest state. Fast intermediate
changes can coalesce. Full scans are a local compromise and must be replaced
with partition checkpoints or validated native CDC for production.

## Phase 5 engagement implementation

The Engagement module conditionally sets the requested state using a Cassandra
lightweight transaction per actor. Repeated PUT and DELETE calls are idempotent.
A new repost activation allocates a timeuuid. The Kafka worker indexes one
activity in the actor and original feeds. Every fetch checks the active ID
and resolves the current original body. Undo is visible immediately. The
sweep tombstones superseded repost activities for ordinary deletion cleanup.

current.engagement.v1 consumes engagement.v1. Workers read the latest actor
state. Each of 16 stripes per post and kind uses a separate Redis hash tag.
Lua compares the revision and changes the actor field and stripe total
atomically. The app aggregates all stripes with a 1.5 second local cache.
Redis connection errors fall back to counting canonical rows. Every 12
seconds the repair loop batches canonical states by stripe and reconstructs
the sum under the same Lua guard. Newly arrived higher revisions survive
an older repair batch. Missing cache keys can temporarily undercount until
repair. A single Redis instance models slot boundaries locally.

## Trending independent of search

Normalize Unicode hashtags once per post and retain them alongside the
canonical ID in Cassandra. Recompute the configured number of five-minute
buckets from visible canonical posts every five seconds. Use 16 Redis stripes
and atomic replacement per bucket to make duplicate processing harmless.
Aggregate all scores before applying the bounded heap. The window and scan
are approximate during concurrent writes. Rebuild after loss from Cassandra.

## Phase 8 hosted media

Limit staging grants to five minutes, validate bytes in
a bounded worker and transcode to separate private output keys. Use a
persistent SQL inbox with unique event IDs and SSE delivery after commit.

## Phase 9 client

React uses one origin for the API, assets and authenticated SSE. Fixed
session cookies never enter browser JavaScript. Only signed object requests
cross origins. Feed requests use a sequence number to ignore superseded
responses. The intersection observer requests the next opaque cursor,
retaining a Load more button for keyboard access. Visible engagement controls
refresh periodically. SSE reconnects with Last-Event-ID and refreshes the
persistent inbox. Revoked sessions must sign in again.

## Phase 6 search projection

Use one local Elasticsearch index with a type filter. Kafka group
current.search.v1 records pending source event IDs in MySQL before committing.
A separate scheduled worker retries Elasticsearch independently. A fresh
index or requested rebuild requeues retained published events. External
versions and persistent deletion markers reject older changes. Rehydrate
results from current canonical state and discard missing or mismatched rows.

## Active hosted development storage

New uploads use the verified India Development bucket. Legacy local rows are excluded from reads and processing. Provider selection is persisted at grant time.
The worker and browser receive separate grants. Only the backend can read
the read-only OAuth volume. Access renewal is synchronized and restricted
to the India accounts endpoint. Signing is pinned to the selected development
project and the returned hostname must match the development object host.

The media key builder uses the authenticated subject at reservation time
and the persisted owner for processing, read grants and staging cleanup.
Viewers are checked separately. Both hosted layouts retain private single-object grants.
