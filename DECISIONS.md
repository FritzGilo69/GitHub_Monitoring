# Engineering Decisions

- Application ID: `com.fritz.gilomonitor`.
- Minimum Android API: 26; compile/target baseline: API 35.
- UI: Kotlin, Jetpack Compose, Material 3, dark-first palette.
- GitHub data: official REST API over HTTPS, API version header `2022-11-28`.
- Background scheduling: unique WorkManager periodic work with a 15-minute minimum plus one-time manual refresh. Android may defer execution.
- Tile: native `TileService`, concise cached state, explicit refresh request, and supported activity launch on user tap.
- Credentials: never embed credentials. Public repository reads require no token; private repository support will use encrypted local credential storage.
- Initial implementation is a vertical slice. Room, DataStore, OAuth, job/log detail, artifact download, and robust API quota handling remain follow-up implementation work.
- A successful GitHub source commit is not evidence of Android compilation or emulator verification. Those checks must be performed and recorded separately.
