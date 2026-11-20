# Contributing to Nyravio

We welcome focused bug fixes, tests, documentation, accessibility improvements, and provider integrations.

## Before submitting

1. Search existing issues and discussions; open an issue for significant architectural or user-facing changes.
2. Keep each pull request focused on one coherent behavior change.
3. Describe expected behavior, reproduction steps, affected components, tests, migration impact, and any user-facing changes.
4. Include unit tests and the appropriate integration or end-to-end coverage. Performance-sensitive changes require before/after measurements under a comparable environment.
5. Run the project's documented checks; if a check cannot run, disclose that explicitly.
6. Add or update public behavioral documentation when the contract changes. Do not commit local agent run logs, customer information, keys, or private planning materials.

## Contribution terms

The public project is distributed under the Apache License, Version 2.0. By contributing, you agree that your contribution is submitted under that license, unless explicitly agreed otherwise in writing.

### Developer Certificate of Origin (DCO)

All commits must carry a `Signed-off-by` line certifying the [Developer Certificate of Origin 1.1](https://developercertificate.org/). This is enforced automatically on pull requests.

Add the sign-off when committing:

```
git commit -s -m "your commit message"
```

The sign-off must use your real name and a valid email address:

```
Signed-off-by: Jane Doe <jane@example.com>
```

If you forgot to sign off, amend the commit:

```
git commit --amend -s
```

For multiple commits, use interactive rebase:

```
git rebase -i HEAD~N --exec 'git commit --amend --no-edit -s'
```

We do **not** require assignment of copyright or a broad relicensing CLA for routine public contributions. Any future change to contribution terms must be explicitly approved and communicated prospectively.

### Third-party code and dependencies

If your contribution introduces a new runtime dependency or bundles third-party code:

1. Verify the dependency license is compatible with Apache-2.0.
2. Add the component to `THIRD_PARTY_NOTICES.md` with its name, version, copyright holder, and license.
3. If the license requires inclusion of its full text and it is not already in `licenses/third-party/`, add it.

Maintainers will preserve the identity and attribution of genuine human or organizational contributors. Automated assistants are not listed as project contributors merely because they generated edits.

## Review principles

We prioritize security, testability, backwards compatibility, clarity, performance, documentation quality, and maintainability over change volume. Not every proposed feature belongs in the core; extension points are preferred where they preserve a coherent product.

## Legal checkpoint

These contribution terms become effective for the public launch only after the project copyright holder and chosen license are formally confirmed.
