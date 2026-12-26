<!--
PR Title Convention (enforced by CI):
Use Conventional Commits: `type(optional-scope)!: concise imperative summary`

Semantic Versioning impact when merged:
- `fix:`                             -> Patch (x.y.Z)
- `feat:`                            -> Minor (x.Y.0)
- `feat!:`, `fix!:`, `BREAKING CHANGE:` -> Major (X.0.0)
- `perf:`, `refactor:`, `docs:`, `test:`, `build:`, `ci:`, `chore:`, `revert:` -> Maintenance / non-bumping

Please keep PRs minimal and single-concern so each merged PR maps cleanly to one SemVer bump.
-->

## Summary

<!-- Briefly describe what this PR changes and why. -->

## Linked Issue(s)

<!-- e.g. Closes #123 -->

## Verification

- [ ] PR title follows Conventional Commits (`type(scope)!: summary`) and scope is minimal / single-concern.
- [ ] `./gradlew :26.2:test` passes locally (and `:processor:test` if annotation processors were touched).
- [ ] Updated `UPDATES.MD` if this change is user-facing (or not applicable).
