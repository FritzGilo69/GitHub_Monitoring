# GitMon

Universal GitHub Repository and Build Monitor for Android.

GitMon monitors arbitrary public and authenticated GitHub repositories, branches, commits, GitHub Actions workflow runs, jobs, and artifacts. Its defining Android integration is a native Quick Settings tile backed by cached monitoring state and persistent background synchronization.

## Project status

The repository is being bootstrapped. Features are marked complete only after implementation and verification.

## Engineering baseline

- Kotlin, Android Gradle Plugin, Jetpack Compose, Material 3
- MVVM / repository-oriented architecture
- GitHub REST API over HTTPS
- Room persistence and DataStore preferences
- WorkManager periodic and one-time synchronization
- Android TileService and notification channels
- Android Keystore-backed credential encryption

## Build

Open this repository in a recent Android Studio release and sync Gradle. The Gradle wrapper is included, so the same commands work on a clean checkout:

```bash
./gradlew assembleDebug
./gradlew test
./gradlew lint
```

For an Android repository without an existing GitHub Actions APK workflow, GitMon can create a repository-local `workflow_dispatch` workflow. It uses the project wrapper when present and falls back to the runner's Gradle installation when the wrapper is missing, then uploads the first debug or release APK it produces as an Actions artifact.

### GitHub token permissions

Monitoring needs repository metadata and read access. The **Build APK** button calls GitHub's workflow-dispatch API, so the saved token must also be allowed to start Actions in the selected repository:

- Fine-grained PAT: select the repository and grant `Actions: Read and write`.
- Classic PAT: grant the `repo` scope for repository workflow access.
- Creating or updating `.github/workflows/...` additionally needs workflow-file write permission (`Workflows: write` and repository contents write access for a fine-grained PAT, or the classic `workflow` scope).

A public repository still requires a write-capable token to start a workflow. If GitHub returns HTTP 403, GitMon now preserves GitHub's reason and identifies the exact operation that was denied.

## Security

Never commit GitHub tokens, OAuth client secrets, signing credentials, or private keys. Public repository monitoring works without authentication. Private repository access requires a user-provided credential with the minimum required read permissions.

## Android limitations

WorkManager provides deferrable, battery-aware execution; it does not guarantee exact polling intervals. Quick Settings tiles show concise cached status and launch the app for detailed information. Android may require the user to add the tile manually through the system tile editor.

See [DECISIONS.md](DECISIONS.md) for architectural decisions and [STATUS.md](STATUS.md) for implementation and verification tracking.
