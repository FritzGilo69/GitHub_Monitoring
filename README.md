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

Open this repository in a recent Android Studio release and sync Gradle. Build with:

```bash
./gradlew assembleDebug
./gradlew test
./gradlew lint
```

## Security

Never commit GitHub tokens, OAuth client secrets, signing credentials, or private keys. Public repository monitoring works without authentication. Private repository access requires a user-provided credential with the minimum required read permissions.

## Android limitations

WorkManager provides deferrable, battery-aware execution; it does not guarantee exact polling intervals. Quick Settings tiles show concise cached status and launch the app for detailed information. Android may require the user to add the tile manually through the system tile editor.

See [DECISIONS.md](DECISIONS.md) for architectural decisions and [STATUS.md](STATUS.md) for implementation and verification tracking.
