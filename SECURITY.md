# Security policy

## Reporting a vulnerability

Please report it privately, not in a public issue: on GitHub, open
[Report a vulnerability](https://github.com/zcecc22/caret/security/advisories/new). Say which
version you use, what an attacker needs and what they get. A way to reproduce it helps most.

Caret is maintained by one person, so there is no guaranteed response time. You will be credited in
the advisory unless you'd rather not be. There is no bounty.

A flaw in the upstream app, [Shellwave](https://github.com/LordOfPolls/Shellwave), or in a library
belongs with that project. Tell Caret too if it affects Caret.

## Which versions get fixes

Only the latest release. A fix is published as a new version, not backported.

## What counts

[`docs/SECURITY-MODEL.md`](docs/SECURITY-MODEL.md) says what Caret protects against and what it
doesn't. Anything that breaks a promise there is a vulnerability.
