# Security Policy

## Supported versions

This is a private project without releases. Security fixes are applied on a
best-effort basis.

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
profiles. The one keystore here, `androidApp/debug.keystore`, is a debug key with
a public password: it lets one test build replace another and proves nothing.
Report accidental exposure immediately so credentials can be rotated.
