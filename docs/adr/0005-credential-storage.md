# 0005: Remember integrations without storing secrets in Room

Status: accepted design, 2026-12-05. Platform adapters are not implemented or verified yet.

A user connects Last.fm or Spotify once. On the same device, the app restores the
connection after restart if the credential is still valid. The online no-key
workflow remains available regardless of these optional connections.

- A platform `CredentialStore` stores Last.fm API keys and OAuth tokens. Start
  with macOS [Keychain Services](https://developer.apple.com/documentation/security/keychain-services).
  Use [Windows Credential Manager](https://learn.microsoft.com/en-us/windows/win32/api/wincred/)
  and [Secret Service](https://specifications.freedesktop.org/secret-service/latest/)
  on supported Windows/Linux environments after platform validation.
- Room stores provider, non-secret settings and an opaque local reference, not
  the key or token. The app derives availability by looking up the reference;
  a stored reference does not imply a valid connection.
- Spotify uses public-client OAuth PKCE. The app can store its public client ID
  as configuration and the user's tokens in the credential store. It never
  accepts or embeds a Spotify client secret.
- If storage is locked or unavailable, say so and offer connection for the current
  session only. Do not fall back to plaintext files or Room. An expired or revoked
  credential is a reconnect state, not an assertion that the integration is ready.
- Disconnect clears locally stored credentials and connection metadata. Report
  remote revocation separately if supported; deleting a local token cannot
  claim to revoke it on the provider.
- Credentials are never included in exports, diagnostics, workflow replay,
  backups made by the app, ordinary CI or synced application data. Multi-device
  synchronization is outside this decision.
- Acceptance: restart reuses a saved credential; a locked/missing store is a
  typed outcome; disconnect removes the stored secret; repository/exports/logs
  contain no secrets. CI fixtures use a fake credential store, never real keys.
