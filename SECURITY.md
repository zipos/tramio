# Security Policy

## Supported versions

Test builds for the author and friends are published as pre-releases. Only the
newest one is supported, on a best-effort basis.

## Reporting a vulnerability

Please **do not** open a public GitHub issue for security-sensitive reports.

Email the repository owner via GitHub profile contact or open a private
security advisory on GitHub if enabled for this repository.

Include:

- Description of the issue and potential impact
- Steps to reproduce
- Affected paths or commit hash

We aim to acknowledge reports within 7 days.

## Secrets

Do not commit API keys, signing keys, `.env` files, keystores, or provisioning
profiles. Report accidental exposure immediately so credentials can be rotated.

APKs from this repository's releases and CI are signed with a key that is not in
the repository. SHA-256 of its certificate:

    C7:18:2A:26:C3:A0:D4:E2:07:7D:0F:55:6C:8A:E4:C9:6B:C5:52:EB:A1:7C:CA:14:15:D4:32:63:57:2A:11:7F

Builds made before 29 December 2026 carry a public debug key and cannot be
updated: remove them first.
