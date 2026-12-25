# Reporting a security issue

Keep suspected security issues out of public issues, pull requests and screenshots. This includes problems with sign-in, account separation, private messages, drafts, attachments or APK authenticity.

In this repository, open **Security → Advisories → Report a vulnerability** if available. GitHub explains [how private reporting works](https://docs.github.com/en/code-security/security-advisories/guidance-on-reporting-and-writing-information-about-vulnerabilities/privately-reporting-a-security-vulnerability). If the button is missing, ask the maintainer for a private reporting channel without describing the issue publicly.

In the private report, include:

- App version or source revision, installation source and Android version.
- Affected screen or operation, expected behavior and impact.
- Minimal steps with synthetic data, using only accounts and systems you control.
- For a suspicious APK, its source and SHA-256 checksum.

Never send passwords, tokens, cookies, sign-in links, private keys, personal messages or full network captures. If you suspect an APK has been altered, leave it uninstalled and [check the file and signer](docs/verification.md).
