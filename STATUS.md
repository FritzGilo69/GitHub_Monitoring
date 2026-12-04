# GitMon Implementation Status

This is an engineering progress ledger, not a release-readiness claim.

## Implemented in the current branch

- Android Gradle project and application ID `com.fritz.gilomonitor`.
- Compose dark-first dashboard and basic repository add/remove.
- Arbitrary GitHub `owner/repository` or HTTPS repository URL input.
- GitHub REST calls for repository metadata, branches, commits, Actions runs, jobs, artifacts, workflows, issues, pull requests, releases, languages, contributors, check runs, and root directory contents.
- Workflow status normalization that does not classify neutral/skipped as failure.
- Confirmed workflow operations: cancel active runs, rerun failed jobs, rerun complete runs, and manually dispatch discovered workflows on the selected branch.
- Repository root file listing with links to inspect files and directories on GitHub.
- Latest run summary and best-effort job outcome summary persisted locally and displayed with a direct GitHub run link.
- Manual refresh and unique periodic WorkManager scheduling (15-minute minimum, subject to Android deferral).
- Native Quick Settings TileService declaration, status projection, and tap-to-refresh/open behavior.
- Encrypted token storage via AndroidX Security Crypto and a token-entry dialog.
- Vector launcher/Quick Settings assets.
- Initial unit tests for workflow-state normalization.
- GitHub Actions workflow for debug build, unit tests, lint, and APK artifact upload.

## Not yet implemented

- Issues, pull requests, releases, language breakdown, and top-contributor inspection are implemented in the repository explorer.
- Room entities/DAO/database and migrations (currently repository/run cache uses SharedPreferences).
- DataStore-backed settings and per-repository preferences.
- OAuth Device Flow, token scopes/permission diagnostics, token validation/revocation checks.
- Branch selection and branch-specific workflow/commit browsing are implemented; branch comparison and independent per-branch monitor schedules remain pending.
- Latest commit check-run inspection is implemented; full commit-status comparison and pagination remain pending.
- Workflow detail and job/step inspection UI; direct job-log navigation is available, but bounded in-app log retrieval remains pending.
- Artifact listing and authenticated Android Download Manager handoff are implemented; archive validation and APK inspection/install handoff remain pending.
- Notification event detection, deduplication, channels, and per-repository controls.
- ETag/conditional requests, robust rate-limit parsing, retry-after scheduling, and request cancellation.
- Repository rename/transfer/deletion reconciliation and configurable retention.
- Full accessibility, light/dynamic themes, tablet layouts, and diagnostics screens.
- Instrumentation tests and real emulator Quick Settings editor verification.

## Verification

- GitHub source commits and repository tree were verified through GitHub.
- GitHub Actions was triggered for the initial vertical-slice commits. At last inspection, the builds were still running; no successful build/test/lint result is claimed.
- No Android emulator is attached to this execution environment. Tile registration, tile editor behavior, process recovery, and APK installation remain unverified on-device.
