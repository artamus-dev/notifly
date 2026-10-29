# Security policy

notifly handles personal financial data, so security reports get priority over feature work.

## Reporting a vulnerability

Please report privately through GitHub: open the repository's **Security** tab and choose
**Report a vulnerability**. Do not open a public issue, pull request or discussion for a
suspected vulnerability.

Include what you can:

- the affected version (Settings > About, or the release tag) and Android version;
- steps to reproduce, or a proof of concept;
- what an attacker gains, and what access they need first (physical, another installed app,
  same Wi-Fi, a message to the victim, and so on).

Use synthetic data only. Never send real notification text, screenshots of real balances,
backup files or databases from a real ledger.

## What to expect

notifly is maintained by one person, so these are targets, not guarantees:

| Step                                  | Target                                         |
| ------------------------------------- | ---------------------------------------------- |
| Acknowledge the report                | 7 days                                         |
| Confirm or decline, with reasoning    | 14 days                                        |
| Fix released for high/critical issues | 30 days after confirmation                     |
| Public disclosure                     | After the fix ships, or 90 days, whichever is first, agreed with you |

Fixed issues are listed in `CHANGELOG.md` and, when users are affected, in `KNOWN_ISSUES.md`.
Reporters are credited unless they ask not to be. There is no paid bug bounty.

## Supported versions

notifly is pre-release. Only the latest release on
[GitHub Releases](https://github.com/kryoware/notifly/releases) receives security fixes;
update before reporting if you can.

## Scope

In scope:

- the Android app in this repository (`app/`, `shared/`), including release APKs and AABs;
- the build and release pipeline (`.github/`, `tools/`);
- the public site and docs built from this repository.

Especially interesting: anything that sends notification text, shared images or ledger data
off the device; reads the encrypted database, preferences or backups without the device or
password; bypasses the app lock; lets another app inject or read captures; or makes
unconfirmed data move the headline balance.

Out of scope:

- issues that require a rooted or already-compromised device, or malware granted
  accessibility access (see `docs/THREAT_MODEL.md` for why);
- someone holding your unlocked phone with the app open;
- fake review items from an allow-listed SMS or chat app (accepted limitation KI-030);
- third-party services (GitHub, Sentry, Google Play) except where notifly misconfigures them;
- the self-hosted sync server, which has its own policy in
  [kryoware/notifly-server](https://github.com/kryoware/notifly-server/blob/main/SECURITY.md).

## Design documents

- [`docs/THREAT_MODEL.md`](docs/THREAT_MODEL.md): what we protect, from whom, and the known gaps.
- [`docs/agents/security.md`](docs/agents/security.md): the deliberate controls and where the
  code enforces them.
