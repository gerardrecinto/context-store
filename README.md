# context-store

**Customer context for AI agents: an event log, a structured memory store, and a retrieval layer that enforces who may see what.**

**[Live page: gerardrecinto.github.io/context-store](https://gerardrecinto.github.io/context-store/)**

[![ci](https://github.com/gerardrecinto/context-store/actions/workflows/ci.yml/badge.svg)](https://github.com/gerardrecinto/context-store/actions/workflows/ci.yml) Java 17 | one runtime dependency (Jackson) | MIT

An agent that personalizes needs customer context. It also must not read what its purpose does not allow. This service puts that rule in the read path, so ranking, search and history all follow the same policy.

```
events (append-only log) --> memory store (timeline per key) --> retriever --> agent
        |                          |                                |
   schema checks             lineage to event id          policy first, then rank
   dedupe, dead letter       late events slot in          every read is audited
```

## Run it

Needs Java 17+ and Maven.

```
git clone https://github.com/gerardrecinto/context-store && cd context-store
mvn -q package
java -jar target/context-store.jar demo
```

Output from a real run (synthetic customer):

```
ingest e5 again                   -> DUPLICATE (event id already ingested)
ingest e8 inferred sensitive      -> REJECTED (inferred values cannot set sensitive field filing_status)
ingest e9 bad type                -> REJECTED (unknown type: purchase)

PURPOSE PERSONALIZATION  query: "refund email preference"
  preference.channel               email              score=2.793 src=user_stated event=e5
  support_contact.topic            refund delay       score=1.262 src=system_observed event=e7
  profile_update.email             alice@example.com  score=0.187 src=user_stated event=e1
  withheld by policy: 1

PURPOSE ANALYTICS  query: "refund email preference"
  preference.channel               email              score=2.353 src=user_stated event=e5
  profile_update.email             h:ff8d9819         score=0.210 src=user_stated event=e1
  withheld by policy: 1

HISTORY preference.channel (SUPPORT)
  push   from 2026-09-06 to 2026-10-06 (event e4)
  sms    from 2026-10-06 to 2026-11-30 (event e3)
  email  from 2026-11-30 to now (event e5)
```

Same customer, same query. Analytics gets the email masked and never sees the filing status. The "refund delay" note matched the query text, but it is personal data, so analytics gets it masked and masked values are not searchable: it does not appear at all.

## What it does

| Area | Behavior |
|---|---|
| Event model | Typed events (profile, preference, activity, support). Append-only JSONL log is the source of truth. |
| Data quality | Schema per type, allowed attributes, size limits, clock-skew check, known sources only. Bad events go to a dead-letter file with the reason. Ingest is idempotent by event id. |
| Memory store | Each key keeps a timeline of values. A late event lands in its place and does not overwrite a newer value. Replaying the log in any order gives the same state (tested with a shuffled 300-event replay). |
| Lineage | Every fact carries its event id and source. `/history` returns every value with valid-from and valid-to. |
| Access control | Per key sensitivity (public, personal, sensitive) and per purpose decision (allow, mask, deny). Unknown keys are sensitive. Model-inferred events cannot set sensitive fields. |
| Retrieval | BM25 over visible facts, weighted by source confidence and a 90-day recency half-life. Policy runs before ranking, so hidden facts cannot change scores or be found by searching for their values. |
| Audit | Every read records caller, purpose, what was returned and what was withheld. Audit endpoint needs a bearer token and is off if none is set. |

## HTTP API

```
java -jar target/context-store.jar serve --port 8080 --data ./data
```

Binds to 127.0.0.1 only.

```
curl -XPOST localhost:8080/events -d '{"id":"e1","subject":"cust-1","type":"profile_update","attrs":{"email":"alice@example.com","filing_status":"single"},"source":"user_stated","occurredAt":"2026-12-01T00:00:00Z"}'
curl "localhost:8080/context?subject=cust-1&purpose=analytics&q=email" -H "X-Caller: agent-1"
curl "localhost:8080/history?subject=cust-1&key=profile_update.email&purpose=support" -H "X-Caller: agent-1"
CONTEXT_AUDIT_TOKEN=dev java -jar target/context-store.jar serve   # then: curl localhost:8080/audit -H "Authorization: Bearer dev"
```

Status codes: 201 accepted, 200 duplicate, 422 rejected by schema, 400 bad request, 403 purpose may not read the key, 413 body over 64 KB.

## Measured

`java -cp target/context-store.jar contextstore.Bench` on an Apple M4, in memory, 100,000 customers:

- ingest: 300,000 events in 0.48 s (about 620,000 events/s)
- query: p50 7 us, p99 18 us over 100,000 reads (max 21 ms)

These are single-process numbers with no disk reads on the query path. They say nothing about a distributed deployment.

## Tests

`mvn verify` runs 15 tests: dedupe, rejection cases, late events, order-independent replay, per-purpose views, masked and denied values not searchable, hidden facts not changing ranking, lineage, history policy, audit, restart recovery, and the HTTP API end to end.

## Limits

- Single node. State is the JSONL files plus an in-memory index rebuilt on start. No clustering, compaction or snapshots.
- Events arrive over HTTP or from the log file. There is no Kafka consumer; `ContextService.ingest` is the seam where one would plug in.
- Caller identity is a header, not authentication. Put it behind a gateway that sets it.
- Retrieval is lexical (BM25). No embeddings or vector index.
- Synthetic data only. Not audited for any compliance regime.

## Layout

```
src/main/java/contextstore/
  Event, Fact, Version      records
  Schema                    ingest validation
  MemoryStore               per-key timelines
  Policy                    sensitivity and purpose decisions
  Retriever                 policy, then BM25 x confidence x recency
  Audit, ContextService     read audit, ingest and query facade
  HttpApi, Main, Demo       API, CLI, demo
```
