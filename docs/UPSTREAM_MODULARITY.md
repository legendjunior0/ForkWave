# Upstream-friendly development

ForkWave is a feature fork of LastWave Native. Keep upstream synchronization and ForkWave integration separate.

## Branch contract

- `lastwave/main` is an upstream mirror/sync point. Do not commit ForkWave-only branding, package IDs, signing configuration, or feature work directly to it.
- Start an upstreamable feature branch from the current `lastwave/main` (or the exact upstream commit named in the PR). Do not start it from ForkWave `main`, another feature branch, or a stale stacked branch.
- One branch and one PR should represent one independently reviewable behavior. Split unrelated work before opening the PR.
- Keep the diff minimal: only feature-owned files, its tests, and unavoidable integration points. Avoid formatting/reworking neighboring code.
- Never include another feature's commits, generated files, local signing material, credentials, or unrelated build/package changes.
- Do not change `applicationId`, namespace, version, signing, native secret allowlists, or CI behavior in a UI/data feature. Identity/build changes require their own explicitly scoped PR.
- Preserve existing providers and working playback paths. Add an adapter or implementation behind an existing interface; do not replace a working provider to add another.

## Modular code boundaries

Prefer small, explicit boundaries over a broad rewrite:

- **Provider / data adapters** own network protocol, parsing, mapping, and provider-specific errors. They must not depend on Compose or screen classes.
- **Domain / playback contracts** expose stable models and interfaces. Provider-specific DTOs stay inside their adapter package.
- **Playback orchestration** consumes contracts and owns queue, prefetch, quality selection, and fallback policy; providers do not mutate player UI state.
- **UI** renders state and sends user intents. Keep network, cryptography, parsing, and cache policy out of composables.
- **Settings** persist configuration through the existing preferences/repository boundary; screens should not write storage directly.
- **Tests** sit beside the boundary they verify. Add regression tests for changed behavior and preserve existing tests.

Use the existing package/module structure first. Introduce a new Gradle module only when it creates a real dependency boundary and can be built/tested independently; do not create modules just to rearrange files.

## Upstreaming checklist

Before requesting review:

1. Rebase or replay only the feature commits onto the latest upstream base.
2. Inspect the complete PR diff and confirm every changed file serves the PR's stated purpose.
3. Confirm no package ID, signing, workflow, unrelated resource, or unrelated feature changes slipped in.
4. Run the narrow unit tests and the app build; report anything that could not be run.
5. Keep the PR mergeable and the branch one feature ahead of its declared base.
