# LAN sync evidence

Evidence for artamus-dev/notifly#182 and the matching notifly-server PR. All data is `[TEST]` synthetic. The evidence server and its database were deleted after the run.

- `02`–`07` screenshots: the real app on an Android emulator pairs over pinned HTTPS with a Docker server, syncs, and refuses a rotated certificate.
- `pair.txt`: `notifly pair` output (pairing code redacted).
- `server-evidence.txt`: server ledger, encrypted DB header, plain-HTTP refusal, TLS 1.3 session.
- `instrumented-run/`: two-emulator `ServerSyncLiveTest` run after the review fixes (10/10 phases).
