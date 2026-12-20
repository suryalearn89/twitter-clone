# Logical schemas (proposed)

IDs are UUIDs, versions increasing BIGINTs, timestamps UTC. First field is
primary key in MySQL unless specified. UQ means unique index.

- Auth registry accounts(user_id, username_norm UQ, email_norm UQ,
  password_hash, request_id UQ, shard_id, state, updated_at), index(state,updated_at).
  Trim and lowercase ASCII handles, trim and case-fold emails by proposed
  product policy, use binary comparisons. Insert both keys in one pending row.
  Route by hash(user_id) via routes(bucket,shard_id,epoch), persist placement.
  User module idempotently inserts profiles(user_id,username,display_name,bio,
  version,updated_at) on that shard. Activate registry only after durable
  confirmation. Retry pending rows by request ID, quarantine conflicting data,
  never release ambiguous reservations. Expose only active accounts.
- sessions(sid,user_id,issued_at,expires_at,revoked_at), index(user_id,expires_at).
  Each MySQL producer owns outbox(event_id,aggregate_id,version,json,sent_at).
- Media objects(id,owner,key UQ,size,mime,status,version). Worker jobs(id,
  original_id,version,bucket,cursor,lease_until,status), unique(original_id,version),
  index(status,lease_until). Store separate per-module databases.

## Cassandra access paths

Parentheses inside the key delimit partition columns. Time sorts descending
with ID as tiebreaker. Use UTC days for feeds, months for authors and hours
for viral conversations. Keep a directory of occupied buckets per parent.
Hash stripes split hot buckets, starting at 64 for viral keys. Split oversized
ranges by epoch with a directory before 100k rows per partition.

|Table|Key|Values|
|---|---|---|
|tweets|((id))|author,created,body,tags,media,kind,parent,root,deleted,version,event_id|
|by_author|((author,month),created,id)|version|
|conversation|((root,hour,stripe),created,id)|author|
|by_original|((parent,day,stripe),created,id)|author,kind,root|
|home|((viewer,day),created,id,generation)|author, seven day TTL|
|deliveries|((id,stripe),viewer,generation)|day,created|
|by_source|((viewer,author,generation,day),created,id)|expiry|
|following|((viewer,stripe),author)|active,generation,watermark,seeds,version|
|followers|((author,stripe),viewer)|generation,version|
|reactions|((tweet,stripe),actor,kind)|active,version|
|notifications|((recipient,month),created,event_id)|actor,target,read|

Use conditional writes for canonical versions and reaction transitions.
Rebuild secondary rows from canonical state and durable change history.
Retain deletion fences through replay. Redis profile keys carry versions,
home sorted sets hold recent IDs and Lua updates colocate actor state and
counter via {tweet:stripe}. Search indexes use keyword IDs, hashtags and
username, analyzed display name and body, date created and long version.
Keep versioned deleted markers to fence stale indexing.

Phase 2 stores pending display names with registry reservations for repair.
Use two routing buckets and persisted placements. Sessions store epoch seconds.

Phase 3 local schema uses timeuuid IDs for chronological scans, daily author
and original reference partitions, and fixed hash stripes for graph edges.
Canonical LWT rows arbitrate writes. Index candidates must pass a fresh
canonical check. Retain tombstones. No physical cascade until Phase 4.

Physical schema in src/main/java/twitter (created on role startup)

- Auth uses accounts(id,username,email,display_name,password_hash,request_id,
  shard,active), routes(bucket,shard) and sessions(sid,user_id,issued,expires,revoked).
  The one INSERT with unique keys is the atomic reservation. A 10-second
  repair task retries batches of 100. Users stores profiles on shard0/shard1.
- Tweets owns current_app.posts, requests keyed by actor and idempotency key,
  days keyed by owner and feed, and feed_entries partitioned by owner, feed
  and UTC day. The original feed indexes both replies and quotes. Write
  reference rows before conditional publication. Missing canonical records
  are skipped. Timed-out creates must retry with the same key.
- Graph owns following keyed by viewer, stripe, author and followers keyed
  by author, stripe, viewer. Reverse candidates precede conditional activation.
  Unfollow changes canonical state and generation. Reverse reads check canonical
  membership. Inactive candidates remain pending later cleanup.

Phase 4 uses registry.change_log for replay and registry.work_items for
idempotent jobs. Cassandra feed_entries stores daily home projections
partitioned by viewer and source generation. A reverse SQL delivery index
supports scoped deletion. Persistent generation watermarks fence old jobs.

Phase 5 reactions use ((post,kind,stripe),actor) with active, revision and
a timeuuid activity ID. Repost aliases map activity to actor and original.
Redis hashes colocate a stripe total and per-actor version/state fences.
Reconcile from Cassandra with a compare-and-swap fence against writes during
the scan. Cache aggregate results briefly. All Redis keys are project scoped.

Phase 7 current_app.hashtags stores post_id, revision and normalized tag set.
current:trends:{stripe}:bucket holds Redis sorted sets with a TTL of twitter.trends.window plus 300 seconds (3900 by default).

Phase 8 media records owner, expected size/type, status and attachment.
A durable notification inbox stores sequence, source event ID, actor,
recipient, type, target and read flag. Unique event IDs fence repeat delivery.

Search uses registry.search_queue(eid primary key, pending) and the retained
change_log. Elasticsearch stores keyword document IDs, category, username
and hashtags, analyzed displayName and body, date createdAt and long revision.

search_state(id=1,generation,rebuild) tracks the selected index and
operator request. Versions are external to Elasticsearch. A rebuild uses
a separate numbered index, preserving old generations and tombstones.

uploads.provider is an additive VARCHAR(12) NOT NULL migration with default
local for pre-existing rows. Grant creation records local or stratus.
Processing, thumbnails, retries and reads use the stored provider.

uploads.layout_version INT NOT NULL DEFAULT 1 preserves the flat layout for
every existing row. New reservations explicitly store 2. The persisted owner,
provider, version and media ID determine every subsequent object key.

Local provider rows remain dormant for rollback. Reads, completion, binding
and processing filter to provider stratus. No post or object was migrated.
