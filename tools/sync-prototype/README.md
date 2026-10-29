# Encrypted sync feasibility prototype

> Archived: ADR 0005 was rejected in favour of a self-hosted LAN server ([ADR 0009](../../docs/adr/0009-self-hosted-lan-sync-server.md)). Kept as evidence; do not integrate it.

Throwaway synthetic-data experiment for ADRs 0001-0005. This is not an app feature, a production E2EE protocol, or a deployment-ready server. It cannot accept real Google sign-ins: its verifier uses an ephemeral test signing key and only [TEST] subjects. The default config rejects non-loopback hosts; hosted tests require an explicit temporary config bound to the scratch hostname. No real financial records, live tokens, or production keys are used.

## Run locally

Requires Node 22+ (verified on 24.16.0). From the repository root:

```powershell
Set-Location tools/sync-prototype
npm ci --ignore-scripts --no-audit --no-fund
npm test
```

Wrangler 4.151.1 and jose 6.2.12 are pinned with a lockfile; no app or Gradle dependency changes are needed. There was no existing network/auth/crypto transport to reuse. The existing pending-change queue and SyncTransaction allow-list remain the eventual integration candidates, rather than replacing the local Room ledger.

The test starts local workerd with an isolated D1 database through Wrangler's test harness, seeds schema.sql, and closes the runtime on completion. It writes ignored synthetic evidence under `temp/sync-prototype/` at the repository root. Each run generates fresh fixture keys. Its `vectors.json` contains synthetic key material solely for the Android probe; never substitute real keys or finance data.

## Android interoperability

Claim a device first, following [Device verification and evidence](../../docs/agents/workflow.md#device-verification-and-evidence); `run-android.ps1` refuses a serial this session has not claimed. The probe uses ADB for operations the device driver does not cover; no app is installed, no ledger is opened, and no settings change. The runner sets ANDROID_SERIAL, uses unique synthetic files in `/data/local/tmp/`, and removes those exact files afterwards. PowerShell 7 or later (`pwsh`) is required; the script rejects older shells before compilation or device operations.

Requires JDK 17, the project's Android SDK 37.1 platform, and build-tools 37.0.0. After `npm test`, this is the exact command used on this machine (substitute your claimed serial and JDK path):

```powershell
pwsh -File .\run-android.ps1 -Serial emulator-5580 -JavaHome "$env:USERPROFILE\.gradle\jdks\eclipse_adoptium-17-amd64-windows.2"
```

This compiles AndroidCryptoProbe.java, converts it to DEX, runs it with Android app_process, then verifies the reverse-direction results in Node. It uses ephemeral JCA keys and does not prove Android Keystore or minimum-API behavior.

## Observed result

- 18 local scenarios passed (19 Node tests counting the parent), zero failures/skips. These cover identity-token signature/claims, distinct device proof, approval, account isolation, signed method/path/body/owner/freshness, replay rejection, exact large minor-unit preservation, opaque storage, lost-ack and concurrent retry idempotency, preservation of concurrent versions, revocation, AES-GCM tamper detection, and client-simulated key rotation.
- The corrected hosted run passed the same 18 scenarios (19 Node tests including the parent), zero failures/skips. All three scratch runs have successful Worker and database deletion receipts; no billing settings changed.
- 7 bidirectional cryptographic checks passed on emulator-5580, Android API 37, AndroidOpenSSL: ES256 signatures, AES-GCM, tamper rejection, and RSA-OAEP key wrapping with SHA-256 for both OAEP and MGF1.
- Thirty-request latency samples are recorded separately for local and hosted runs. They include client proof generation and transport and cannot establish compliance with the Free CPU limit.
- `npm audit --omit=dev` reported zero production dependency vulnerabilities. This is not a security audit of the protocol.

Machine-readable evidence: `local-results.json`, `local-latency.json`, `android-summary.json`, `android-result.json`, and `vectors.json` under the ignored evidence directory. Rerunning `npm test` replaces the vectors; rerun the Android probe against the same vectors. Android summary records the vectors' SHA-256 and starts as incomplete when a probe is attempted. The ignored `cpu-schema.json` and `hosted-summary.json` are manually captured historical evidence; automated tests do not generate them.

## What the experiment establishes

A separate user identity and device possession check works in local workerd. D1 can retain immutable encrypted operations, reject stale/replayed proofs, acknowledge retries without duplicate writes, and deny a revoked device while another remains active. The server has public device keys, encrypted wrapped content keys, and encrypted financial envelopes; it receives no content decryption key. ES256 request signatures use WebCrypto's fixed-width format; Android's SHA256withECDSA uses DER, so platform conversion must be explicit. RSA-OAEP must specify SHA-256 for MGF1 as well as the OAEP digest.

The API validates the Google-shaped JWT with jose, but uses a fixture JWKS. It does not test real Google login, JWKS fetch/cache/rotation, Android Credential Manager, or token refresh. Enrollment demonstrates an approved-device authorization gate and transport of an RSA-wrapped test key; the wrapping key is exchanged within the test, so this is not a complete authenticated QR/key-exchange protocol. Rotation generates a fresh client key in the test; revocation does not automatically perform the production key-rotation workflow. A revoked device still decrypts previously obtained ciphertext.

## Before any live sync

- The owner confirmed the signed-in account uses Workers Free with no billing enabled. The subscription API returns HTTP 403, so this is user-confirmed rather than API-verified. No billing enrollment or paid upgrade is permitted.
- Continue representative hosted CPU/D1 measurements, including real Google JWKS retrieval/cache/rotation and cold/warm requests. The small synthetic run is not a capacity or reliability test. Do not infer CPU from wall time.
- Specify and review bootstrap, authenticated QR enrollment, device-bound key storage, recovery, rotation, epoch changes, replay/rollback and server-key-substitution resistance. The algorithms here are experiment choices, not an accepted production cryptographic protocol.
- Define tombstone/history retention, safe reconnect and cloud-deletion generations, cross-record reconciliation, conflict UI/totals, reference matching, durable client queue semantics, pagination, abuse limits, and request-nonce cleanup. The prototype's nonce history is deliberately unbounded; redesign it before anything beyond the isolated run.
- Validate Android Keystore and API 26+, then integrate through androidMain behind domain interfaces. This spike makes no app, iOS, background sync, Room migration, or release verification claim.
- Decide and disclose retention/residency: D1 Free supports seven days of Time Travel, so deleting live rows does not immediately purge recovery history. Database undelete retention is unspecified in the public endpoint docs. An APAC hint is best effort, with no Philippines-specific residency guarantee. See [Time Travel](https://developers.cloudflare.com/d1/reference/time-travel/), [undelete](https://developers.cloudflare.com/api/resources/d1/subresources/database/methods/undelete/), and [data location](https://developers.cloudflare.com/d1/configuration/data-location/).

## Opt-in hosted check

The owner approved a temporary hosted test on the confirmed Free account and accepted the documented backup/residency limits for this personal synthetic prototype. This does not approve those limits for a public release.

```powershell
npm run test:hosted
```

Requires one authenticated Wrangler account, an existing workers.dev subdomain, Workers/D1 write access, and Account Analytics read permission for CPU telemetry. The harness never creates a subscription or changes billing. It generates a unique scratch name, refuses to overwrite an existing Worker, creates a D1 database with an APAC hint, deploys the same synthetic fixture API, runs the scenarios, and deletes only its recorded Worker/database. Token credentials remain in process memory and are not passed as shell arguments or written to artifacts.

`temp/sync-prototype/hosted-resources.json` records exact resources immediately as they are created; each run also keeps its own `hosted-<id>/resources.json`. Results, latency, vectors, and analytics use distinct `hosted-` filenames, preserving the local Android fixtures. The successful run records the scratch name in its result and retains a run-specific results.json. After interruption, inspect the exact resource record and resume cleanup with:

```powershell
node hosted-harness.mjs --cleanup
```

Cloudflare reports CPU quantiles in microseconds, confirmed by a manually captured GraphQL schema introspection in `cpu-schema.json`. Automated tests do not generate this historical file. Analytics are sampled and can lag by several minutes; the returned buckets may omit recent requests. A bucket P99 is not a global P99 or the maximum CPU time of every invocation. Sources: [Workers analytics](https://developers.cloudflare.com/workers/observability/metrics-and-analytics/) and [GraphQL metrics](https://developers.cloudflare.com/analytics/graphql-api/tutorials/querying-workers-metrics/).

The manually captured `hosted-summary.json` is historical evidence and is not generated by automated tests. Available CPU snapshots across the runs contain 36 sampled buckets representing 66 reported requests and zero reported runtime errors. The largest reported bucket P99 was 9.675 ms, close to the documented 10 ms Free allowance. This is limited headroom, not evidence that every request stayed below the limit. The final run's initial analytics query was rate-limited; a later query returned no visible buckets. No further polling was performed. See `hosted-summary.json`, `hosted-analytics.json`, and each run's `resources.json`.

The initial negative-time fixture was sensitive to WAN latency: a timestamp generated only one second beyond the five-minute window could enter the valid window before being checked. The corrected fixture uses ten minutes. Earlier failed runs are retained with their cleanup records; no server time-window policy was loosened.

Real Google sign-in, Android Keystore, recovery/key exchange, and production protocol acceptance remain open in ADR 0005.
