# 0003: Spotify read-back before resuming an uncertain export

Status: accepted design for M4. The pure append and read-back decisions are implemented and
simulation-tested. The HTTP transport, transactional job worker, account access and end-to-end
acceptance steps below are not implemented by this increment.

## Verified protocol boundary (2026-12-05)

- [Add items](https://developer.spotify.com/documentation/web-api/reference/add-items-to-playlist) takes up to 100 URIs per request and returns a snapshot ID. It does not document a request precondition that would make an append atomic with the preceding read. Do not infer playlist capacity from either request limit.
- [Get playlist items](https://developer.spotify.com/documentation/web-api/reference/get-playlists-items) returns a maximum of 50 items per page and requires owner/collaborator access and `playlist-read-private` for private playlist recovery. An incomplete page sequence is never proof of equality.
- [July 2026 API changes](https://developer.spotify.com/documentation/web-api/references/changes/july-2026) document shared Development Mode account quotas and a 429 response with `error.reason=QUOTA_EXCEEDED`. Treat that reason separately from ordinary 429 throttling. Do not guess a quota reset date or automatically continue under another client ID.
- Use [OAuth code with PKCE](https://developer.spotify.com/documentation/web-api/tutorials/code-pkce-flow), state validation, verified redirect and least required playlist scopes. No client secret in Desktop. Live smoke is gated on actual permitted account access, with no test keys in ordinary CI and no mutations without explicit opt-in.

## Decision

Begin with append-only to a known, authorized playlist; no delete or reorder. Preview is read-only.
Store job identity, destination account and playlist ID, desired URIs, initial ordered baseline,
confirmed offset and external snapshot where available. A Room transaction must record the next
operation as in flight **before** sending it. Cancellation stops future calls and leaves an
in-flight write uncertain; it never means a rollback. Persist late success only through a
conditional update matching the same job revision. Store no token in the job record.

On restart, reconcile an uncertain creation separately; never create again automatically and
never attach a playlist based on name alone. For an existing destination, read all pages and
compare ordered contents, multiplicity and version where available. Treat a changed/inconsistent
read, unknown item, unrelated edit, partial batch or ambiguous outcome as reviewable conflict.
If the observed contents exactly match baseline + confirmed prefix + the in-flight batch,
acknowledge that batch without posting it again. If they show only the confirmed prefix after an
ambiguous transport failure, pause: an earlier request could still commit. Resume automatic
retry only for a known rejection/not-sent operation, not an unproven no-op. Do not claim protection
against concurrent edits between read and POST; verify after writes, stop on divergence and
preserve the user's existing items.

Recheck the destination account and permissions after authentication. A 401 can trigger one
refresh; 403 stops for permission review. For ordinary throttling, honor the server's valid
Retry-After and persist the deadline; bounded backoff for safe reads if absent. Quota exhaustion
stops separately, without assumed retry time. Emit typed outcomes only, not raw response bodies
or credential-bearing request details.

## Acceptance steps before any live write

1. In a controlled HTTP fake, add 347 approved mock URIs via 100/100/100/47. Reject the second POST's response after applying it. Recreate the worker from persisted state and reconcile the 200 visible items across four 50-item reads before sending the third POST. Assert exactly four writes, exact order and no duplicates.
2. Simulate timeout without evidence of commit, partial/mixed result, paginated read failure and concurrent edit. Assert no subsequent write pending review. Simulate ambiguous creation and assert no second creation.
3. Simulate both kinds of 429, valid Retry-After, refresh-once 401, 403, cancellation, restart and account change. Assert call counts, checkpoint state, redaction and permitted resume. Verify no append path can remove items.
4. Add synchronize only with explicit diff/confirmation and separately tested conflict behavior. Production auth, data policy and account smoke remain separate gates.
