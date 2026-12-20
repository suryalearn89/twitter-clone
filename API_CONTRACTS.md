# Proposed REST v1

Prefix /api/v1. JSON with UUID strings and UTC ISO timestamps. Require session
except registration and login. Require Idempotency-Key on creates, bind to
caller and request hash, reject mismatched reuse. Lists accept signed opaque
cursor bound to filters and viewer plus limit 1–50 (default 20) and return
{items,nextCursor} with null at end. Use last scanned sort tuple for continuation.

|Method and path|Body or query|Success|
|---|---|---|
|POST /users|username,email,password,displayName|201 profile or 202 pending with requestId, retry same key|
|POST /sessions|usernameOrEmail,password|200 userId,expiresAt and JWT cookie (sub,sid,iat,exp=iat+259200)|
|DELETE /sessions/current|CSRF header|204 revoke sid and clear cookie|
|GET /users/{id}| |200 profile (id,username,displayName,bio,version)|
|PATCH /users/me|displayName,bio, If-Match version|200 profile|
|PUT or DELETE /me/following/{id}| |204 follow or unfollow|
|GET /users/{id}/followers or /users/{id}/following|cursor|200 profile list|
|POST /tweets|body,mediaIds,kind=post/reply/quote,parentId required for reply/quote|201 tweet (input plus id,authorId,createdAt,version)|
|GET or DELETE /tweets/{id}| |200 tweet or 204 owner deletion|
|PATCH /tweets/{id}|body, If-Match version|200 owner edit|
|GET /home or /users/{id}/tweets or /tweets/{id}/replies|cursor|200 tweet list|
|PUT or DELETE /tweets/{id}/like or /tweets/{id}/repost| |204 set or clear|
|GET /search/users|q matching username or displayName only|200 profile list|
|GET /search/tweets|q or hashtag|200 tweet list|
|GET /trends| |200 array of tag,count|
|POST /media|mime,size|201 id,uploadUrl,headers,expiresAt|
|POST /media/{id}/complete| |202 processing|
|GET /media/{id}| |200 status,readUrl when authorized and ready|
|GET /notifications|cursor|200 list of id,type,actorId,targetId,read plus unreadCount|
|GET /notifications/stream|Last-Event-ID|200 SSE notification records|
|PUT /notifications/{id}/read| |204|

Errors return {code,message,requestId}. Use 400 for malformed fields including
handle edits, 401 expired/revoked, 403 ownership, 404 hidden/missing, 409
duplicate, 412 stale edit, 413 oversize, 429 with Retry-After and 503 unavailable.

For local phases use X-CSRF: 1 on mutations and UUID Idempotency-Key on POST.
GET /users/me returns the authenticated profile. Login creates a fresh session
per attempt. Profile updates replace both editable fields.

## Phase 3 local routes

GET /lookup/{username} resolves one exact normalized handle. Full search
is documented below. GET /me/following/{id} returns {following}. Graph lists
return profiles in stripe and UUID order. Tweet lists return newest first.
Use nextCursor until null, including after empty filtered pages. Tweets require
1–280 UTF-16 units, a UUID request key, kind and optional parentId. Use
mediaIds for an optional ready attachment. Editing requires a numeric If-Match. A deleted original
returns 404 on direct reads of any descendant. GET /home was added in Phase 4.

## Home implemented in Phase 4

GET /api/v1/home accepts limit and cursor, returns {items,nextCursor}.
Items are visible posts in descending timeuuid order including self posts.
Followed authors appear after seed processing. Unfollow checks canonical
membership before returning any source. Refresh the first page to see new posts.

Phase 5 adds GET /api/v1/tweets/{id}/engagement returning liked, reposted,
likes and reposts. Set and clear operations return 204. Actor flags are
canonical. Totals are eventual. Repost timeline items use kind repost and
parentId pointing to the original. React to the original ID.

Phase 8 accepts one ready mediaId per post. Use the returned PUT URL and
headers without session cookies. POST complete returns an empty 202.
Poll GET media for processing, ready, failed or rejected and thumbnailUrl.
Inbox SSE supports Last-Event-ID and initial after sequence. The unread
count is computed from persisted recipient rows.

Phase 6 implements GET /search/users?q=, /search/tweets?q= and
/search/tweets?hashtag= under /api/v1. Exactly one filter is allowed.
People match username prefix or analyzed display name prefix. Posts use
all analyzed terms. Tags accept optional # (URL encode as %23), apply
NFKC lowercase normalization and require an exact keyword. Limits are 1–50.
Continue while nextCursor exists, even for filtered empty pages.

Media paths are server-owned. Clients supply neither owner nor key layout.
Use the complete returned grant without constructing paths from viewer IDs.

Local attachment IDs are omitted from post mediaIds. Direct requests for
retired local attachments return 404 without attempting a grant.

GET /api/v1/trends retains the JSON array and adds X-Trends-Window-Seconds
as a decimal count of seconds. The sidebar derives its label from that header.
