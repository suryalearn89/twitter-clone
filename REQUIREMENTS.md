# Twitter clone requirements

## Functional requirements

Implement the following features:

- User registration and login
- User profiles and profile updates
- Unique usernames and email addresses
- Follow and unfollow users
- Create, edit and delete tweets
- Reply to tweets
- Repost and quote tweets
- Like and unlike tweets
- Home timeline
- User profile timeline
- User and tweet search
- Hashtag search
- Trending hashtags
- Image and video uploads
- Real-time notifications
- Pagination and infinite scrolling

## Scalability and fault tolerance

Demonstrate:

- Horizontal application scaling
- Database sharding and replication
- Redis hot-key handling
- Kafka partitioning
- Load balancing
- Rate limiting
- Circuit breakers
- Timeouts
- Connection pooling
- Eventual consistency
- Graceful degradation
- Health checks
- Database and cache recovery

Document the production-scale architecture separately from the local development environment.

Use the following illustrative production design targets:

- 100 million registered users
- 1 billion stored tweets
- 10,000 profile reads per second
- 100 profile updates per second

Estimate the remaining traffic and storage requirements using clearly stated assumptions.

Do not claim that a local deployment has been validated at production scale.

## Frontend requirements

Build a responsive Twitter-inspired user interface with:

- Login and registration pages
- Home timeline
- Tweet composer
- User profile page
- Follow and unfollow buttons
- Like, reply and repost buttons
- Search page
- Trending sidebar
- Notifications page
- Media upload support
- Infinite scrolling
- Loading states and error messages

Connect the frontend to real backend APIs. Do not use hardcoded responses for completed features.

## Security

Implement:

- JWT-based authentication
- Secure password hashing
- Authorization and ownership checks
- Input validation
- API rate limiting
- Secure secret management
- Protection against common web vulnerabilities

Do not hardcode credentials or secrets.

## Testing and observability

Create unit tests, integration tests and end-to-end tests.

Test failure scenarios including:

- Redis downtime
- Elasticsearch downtime
- Kafka consumer crashes
- Duplicate events
- Out-of-order events
- Celebrity tweet traffic spikes
- Concurrent likes
- Concurrent user registrations

Expose metrics for API latency, error rates, Kafka consumer lag, cache hit ratios and database connection pools.

## Confirmed behavior

Reserve normalized username and email together in a global MySQL transaction.
Recover interrupted shard activation. Handles are immutable. User search matches
only display name and username. Each JWT session ends exactly 72 hours after login.
Activity never extends expiry. Require login again. Logout immediately revokes that
session server-side. Seed only the latest 5–10 available posts on follow, then use
CDC with hybrid celebrity reads. Filter unfollowed authors immediately and clean
only that viewer's entries asynchronously, protecting later follows.
Hide replies and quotes of missing originals on reads. A Kafka consumer durably
schedules resumable batched cleanup by original ID across authors and timelines.
Use private direct presigned uploads with validation through Zoho Catalyst Stratus
only. Keep legacy local posts visible without attachments.

## Revised application deployment

Use one modular Spring Boot process and one application container, including
React. Modules call each other directly. Data services remain external.
This supersedes independent application service deployment.
