# CI verification

The `Verify` workflow runs on pull requests and main pushes. It separates Gradle wrapper
integrity, Kotlin formatting/static analysis, JVM and Room contract tests, CLI fixture archives,
packaged Linux Desktop startup, and macOS packaging plus an isolated native Keychain test.

Provider tests do not use real credentials. The macOS test generates a temporary local Keychain
using synthetic data. The macOS distribution builds in that same job, without another runner.
Linux launch uses the packaged app and does not make provider requests. No package is published.

The KSP Gradle marker and implementation resolve directly from Maven Central, which hosts both
pinned artifacts. The Gradle Plugin Portal remains available for other plugins. This is a
repository route change, not a version upgrade or a change to strict dependency verification.
