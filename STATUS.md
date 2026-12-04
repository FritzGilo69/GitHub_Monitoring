# GitMon Implementation Status

This is the engineering ledger for the current `main` branch. "Implemented" means source code exists; "verified" means the relevant automated or device test has passed. These are tracked separately.

## Implemented in source

### Repository and GitHub data
- Add/remove arbitrary `owner/repository` names and HTTPS GitHub URLs; multiple repositories.
- Dashboard search, build-state filters, repository visibility, latest run, job and artifact summaries.
- Repository metadata, branches, commits, workflow runs, jobs, artifacts, workflows, check runs, issues, pull requests, releases, languages, contributors, and repository contents.
- Branch selection, branch comparison, nested Explorer navigation, file preview with size and text limits.
- Pagination for branches, issues, pull requests, releases, contributors, commits, and workflow runs.
- Workflow dispatch input parsing and validation; unsupported manual-dispatch workflows are rejected.
- Android APK build workflow dispatch checks and APK file-picker installation handoff.
- Issue create/edit/comment/close/reopen; PR review and changed-file summaries.
- Workflow cancel, rerun, and rerun-failed-jobs actions.

### Monitoring, notifications and Android integration
- WorkManager periodic sync (15-minute minimum, subject to Android scheduling) and queued manual refresh.
- Quick Settings TileService reads cached state and can enqueue a refresh without requiring the Activity to be open; tile editor/device behavior remains unverified.
- Failure and recovery notification channel and runtime Android 13+ notification permission request.
- Per-repository Alerts switch.
- Failure notifications deduplicated by workflow run ID; recovery notification on failed-to-passed transition.
- Repository-scoped cached state is cleared when a repository is removed.
- Failed section requests preserve previously loaded section data and surface warnings; load cancellation is propagated.

### Authentication and artifacts
- GitHub personal access token encrypted at rest with AndroidX Security Crypto.
- In-app token validation against GitHub's authenticated-user endpoint; reports account identity, available classic OAuth scopes, accepted scopes where returned, and rate-limit remaining.
- Fine-grained PAT permission details are not exposed by the classic OAuth scope headers; users are directed to GitHub settings for those permissions.
- Authenticated artifact ZIP downloads, safe redirect behavior, progress, cancellation, temporary-file cleanup, APK extraction, sharing and installer handoff.
- APK extraction enforces a 512 MB limit and uses a temporary output file.

### Tests and CI
- Unit tests exist for workflow-state normalization, workflow input validation, Android project detection, and status aggregation.
- GitHub Actions workflow assembles a debug APK, runs unit tests and Android lint, then uploads the APK when all preceding steps pass.

## Still incomplete or requiring additional implementation

### Persistence and settings
- Room database entities, DAOs, database migrations, and migration from the current SharedPreferences cache.
- DataStore-backed app settings and per-repository settings. The current Alerts toggle is persisted in SharedPreferences.
- Durable, structured sync history and configurable cache/download retention.

### Authentication
- OAuth Device Flow. This requires a registered GitHub OAuth App client ID; no client ID is configured in this repository.
- Token revocation/status monitoring and complete fine-grained repository permission diagnostics.
- Clear, action-specific permission guidance for every write operation.

### Monitoring and API reliability
- ETag / conditional request caching and 304 handling.
- Full rate-limit model, reset-time display, Retry-After scheduling, and adaptive request budgeting.
- Consistent request cancellation across all API and UI flows.
- Per-repository and per-branch monitoring schedules.
- More complete repository rename, transfer, deletion, archived and access-loss reconciliation.
- Better sync outcome history and diagnostics for partial failures.

### GitHub feature depth
- Complete in-app workflow detail, bounded logs and step-level navigation.
- Full commit status/check comparison across selected commits.
- More complete PR review conversations and review actions.
- Comprehensive artifact archive validation, multiple APK selection, download history, resumable/background download recovery, and package metadata inspection.
- Gradle settings and application-plugin inspection now detects arbitrary included module paths (up to 24 candidates) and rejects library-only modules; dynamic Gradle includes and unusual plugin aliases still need coverage.
- Filter the Build APK workflow picker before selection based on verified APK artifact production.

### UI, accessibility and device coverage
- Full professional UI refinement and visual consistency review across all screens.
- Complete light theme, system theme selection and dynamic color.
- Accessibility audit: semantics, TalkBack, contrast, font scaling and touch targets.
- Tablet / foldable adaptive layouts.
- Dedicated diagnostics and settings screens.
- Instrumentation and Compose UI tests.
- Real-device/emulator verification for Quick Settings editor, background process recovery, reboot behavior, notification delivery, downloads and APK installation.

## Verification snapshot

- Latest known completed CI for the earlier commit `0eec7a41`: debug APK assembly, unit tests and lint passed.
- Newer changes for token diagnostics, cancellable artifact downloads, notification preferences and stale-data handling are committed after that run; their CI must complete before those changes are considered build-verified.
- No emulator is attached to the current execution environment. Quick Settings, notification delivery, installer handoff and process-death behavior are not device-verified.
- Do not treat a source commit, queued workflow, or APK assembly alone as a release-ready build.
