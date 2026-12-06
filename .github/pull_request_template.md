## Purpose
<!-- One feature/fix, in one or two sentences. -->

## Upstream base
- Upstream repository: `Clash-Projects/LastWave-Native`
- Base branch / commit: <!-- lastwave/main and current upstream SHA -->

## Scope
- [ ] This PR contains one independently reviewable feature/fix.
- [ ] Every changed file is required for this scope; unrelated changes were removed.
- [ ] No commits or changes were copied from another feature branch.
- [ ] Existing working providers/playback paths are preserved.

## Modular boundaries
- [ ] Provider-specific code stays behind an adapter/contract.
- [ ] UI contains no provider networking, parsing, signing, or cache-policy logic.
- [ ] Settings use the existing repository/preferences boundary.
- [ ] Tests cover the changed behavior.

## Integration safety
- [ ] No applicationId/namespace/version/signing/CI changes unless this PR is specifically about build identity or CI.
- [ ] No secrets, keystores, generated artifacts, or local files.
- [ ] Diff reviewed against the declared upstream base.
- [ ] Build and relevant tests run (or limitations documented).
