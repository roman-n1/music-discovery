# 0002: Desktop fixture harness and durable work boundaries

Status: historical fixture design. [ADR 0004](0004-capability-levels.md) supersedes the offline
product assumption. The fixture is now test-only; the durable work boundaries below still apply.

## Decision

Use the same archive validation and Generator for CLI and Desktop. The Desktop's first usable
workflow previews the synthetic local demo and writes a ZIP only after a separate export action.
It must identify itself as synthetic and not present fake provider connection status. This is an
increment to M3, not completion of its recipe editor, history or persistence requirements.

In the JVM host, the root Decompose component owns navigation. Each screen owns a retained Actron
store; screens expose immutable projections and explicit intents. Compose does not initiate
network requests or decide export eligibility. The simple offline preview may be recomputed by
the user, unlike a real generation run or export job.

Introduce Room when introducing saved recipes and durable jobs. The database is the only owner
of checkpoint/run records. A worker outlives screen recreation; no UI lifecycle owns a remote
side effect. Commit a remote mutation's intent before sending it, then reconcile an uncertain
outcome instead of replaying writes. Store neither credentials nor provider observations without
an explicit storage policy. Keep all platform-specific file selection and token storage behind
the host boundary. Build and smoke tests must exercise the retained store and actual Desktop
host independently; passing JVM unit tests does not prove a platform build starts.

## Alternatives

Putting the same job in a retained screen store would survive composition recreation, but not
process restarts or removal from the navigation stack. A desktop-only database would leave the
required KMP schema and recovery path unverified.
