# Proposed Kafka v1

JSON envelope with required eventId UUID, eventType string, entityId string,
entityVersion positive integer, timestamp UTC RFC3339, schemaVersion 1 and
payload object. Composite IDs join UUIDs with /. Never publish secrets.

|Topic|Key|Types|Required payload|Groups|
|---|---|---|---|---|
|users.v1|userId|Activated,Updated|username,displayName|search,profile-cache|
|graph.v1|viewer/author|Followed,Unfollowed|viewer,author,generation,watermark|timeline,reverse-graph,notify|
|tweets.v1|tweetId|Created,Updated,Deleted|authorId,createdAt,kind,parentId nullable, body and hashtags except deletion|timeline,search,trends,cascade,notify|
|engagement.v1|tweet/actor/kind|Liked,Unliked,Reposted,Unreposted|tweet,actor,kind,active|counts,notify,timeline|
|media.v1|mediaId|Uploaded,Ready,Rejected|ownerId,objectKey|processor|
|notifications.v1|recipientId|Issued,Read|notificationId,actorId,kind,targetId|inbox,push|

Propose 3 local partitions and 24 production initially per topic, seven days
retention. Measure throughput before scaling. Add optional fields compatibly,
migrate breaking changes via parallel topics. MySQL outbox relay marks sent
after broker ack. Cassandra native CDC readers per replica consume only durable
commit-log offsets and checkpoint after ack. Persist stable mutation ID and
version in source row. Deduplicate replica copies. Monitor disk and backpressure.

At least once. Commit contiguous offsets after durable effects or durable job
insert. Upsert absolute state by version, reconcile gaps from source and process
generation-specific cleanup independently. Track event IDs for additive effects.
Retry with jittered exponential delay then persist original record, reason and
offset to topic.dlq before advancing. Alert on lag and replay through same guards.

Phase 3 emits no Kafka records. Before enabling CDC, migrate mutation IDs,
verify replica replay and backfill existing canonical rows. Deletion jobs,
seed batches and delivery cleanup remain Phase 4 work.

Phase 4 supersedes the native CDC proposal locally. Stable event IDs derive
from topic, entity key and version. The poller can skip intermediate versions.
Consumers treat records as invalidations and recheck authoritative state.

The internal timeline group current.timeline.v1 ingests users.v1, tweets.v1
and graph.v1. It checks the event against its durable source envelope and
forwards malformed or foreign messages to projection.dlq. It commits only
after a durable job insert or dead-letter acknowledgement. Jobs retry with
exponential delay capped at 60 seconds. A missing job causes relay redelivery
after 30 seconds. The unique event ID guards replay. To rebuild intentionally
reset done on the affected work_items rows. Test replay is scoped to one edge.

For engagement.v1 the consumer reads the current Cassandra actor state and
revision before applying count changes. Repost activity IDs change on a new
activation. Duplicate and older events cannot decrement or increment twice.

The engagement.v1 key is tweet UUID/actor UUID/like or repost. Payload
includes activity (timeuuid), active (boolean), actor, tweet and kind.
A separate group current.engagement.v1 persists events to the shared
work_items queue. Projecting a repost writes an activity which also enters
tweets.v1. Retired activities are fenced by the canonical reaction revision.

tweets.v1 now carries deduplicated NFKC lowercase hashtags. Removal clears
the Cassandra hashtag projection. Trending aggregates canonical state.

The local Phase 8 inbox consumes the existing graph, engagement and tweet
jobs directly, deduplicated by source event ID or reply ID. SQL inbox
sequence numbers are SSE IDs. Media processing polls committed upload
state. Separate outbound media and notification topics remain proposed.

current.search.v1 consumes users.v1 and tweets.v1. Commit after durable
enqueue. Retry indexing independently and keep deleted records as fences.
