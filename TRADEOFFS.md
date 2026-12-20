# Decisions and validation gates

- Central uniqueness limits registration throughput but prevents races across
  shards. Pending records trade immediate availability for recoverability.
  Online session checks cost a primary lookup to guarantee logout.
- Hybrid timelines limit celebrity write amplification at the cost of merge
  latency. Membership and ancestor checks add reads but protect visibility
  during projection lag. Bounded cleanup avoids long Kafka poll stalls.
- [Cassandra 4.1 native CDC](https://cassandra.apache.org/doc/4.1/cassandra/operating/cdc.html)
  exposes commit logs. No Kafka connector is assumed. Before enabling writes
  prove exact patch compatibility, replica deduplication, restart, disk-full
  behavior and replay in a Phase 3 spike. Local CDC stays off until drained.
- Redis and search are rebuildable. Sharded counts need reconciliation.
  Mutable trend scans are approximate even when summing every shard before ranking.
- Separate storage adapters isolate signing and validation differences.
  Local MinIO success cannot establish hosted Stratus compatibility.

The local app uses generated MySQL root credentials for schema bootstrapping,
a single local rate budget and a short Redis TTL. Production needs least
privilege, distributed limits and version-fenced invalidation. A racing read
can repopulate a stale profile for up to 30 seconds.

Phase 3 limits scans to 200 candidates per page and resolves ancestors by
point reads. Deep threads or large graph pages can time out. Local RF1 cannot
demonstrate failover. Day buckets and 16 graph stripes have no automatic
split yet. Inactive candidates, idempotency claims and tombstones accumulate.

The approved single deployment removes network failure modes between modules
and reduces local JVM overhead. Updates and scaling now affect all modules
together. The CSRF header and request attributes replace internal HTTP identity
forwarding. All modules share a process failure domain.

Phase 4 uses monotonic celebrity promotion. Demotion needs historical backfill
and is deferred. Home reads one partition family per source and validates
against Cassandra even when Redis is available. This favors correctness after
partial cache loss. Seeds freeze when the first projection reads the follow
watermark. Shared SQL delivery indexes and the single work loop trade scale
for resumable local cleanup. Removing processed rows is the batch checkpoint.
Change capture retains the last observed version per entity in process memory.
Retention and bounded scans are required for production.

Phase 5 prioritizes deterministic recovery over throughput. Reconciliation
currently scans all reaction and post rows and uses one Lua batch per stripe.
This is suitable for local volume only. Large stripes require bounded,
checkpointed rebuilds. The one-process aggregate cache is short-lived and
non-durable. Browser counts refresh after changes and periodically. Broker
or Redis outages delay projections while canonical edits remain readable.

RustFS runs locally only. Signed staging PUT grants are reusable until expiry.
The worker checks the declared size and signature, decodes a private snapshot
and publishes separate outputs. It does not perform antivirus scanning.
Grant issuance cannot enforce a storage quota. Expired staging and orphan
objects need lifecycle rules. Existing signed reads last up to five minutes.
Inbox events inherit version polling coalescence. SSE uses an in-process
connection list and rechecks session revocation on each push cycle.

Phase 6 uses search_after sorted by username or descending creation time,
then ID. HMAC binds cursors to viewer and criteria. There is no point-in-time
snapshot. Results can change while paging. Search rebuilds rely on retained
published envelopes and one indexing worker. Rebuilds leave old generations
intact. Replays use strict external versions. Reposts are excluded to avoid
duplicate original text. The local index uses one primary, no replicas.
