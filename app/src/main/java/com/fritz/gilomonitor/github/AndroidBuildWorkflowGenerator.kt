package com.fritz.gilomonitor.github

/**
 * Produces a conservative, repository-local GitHub Actions workflow for a
 * conventional Android Gradle project. The workflow only builds a debug APK;
 * it does not publish releases, upload source code, or request extra secrets.
 */
object AndroidBuildWorkflowGenerator {
    const val PATH = ".github/workflows/gitmon-android-build.yml"

    fun gradleDebugApkWorkflow(): String = """
        name: GitMon Android APK

        on:
          workflow_dispatch:

        permissions:
          contents: read

        concurrency:
          group: gitmon-android-${'$'}{{ github.repository }}-${'$'}{{ github.ref }}
          cancel-in-progress: false

        jobs:
          build:
            name: Build Android APK
            runs-on: ubuntu-latest
            timeout-minutes: 30
            steps:
              - name: Checkout source
                uses: actions/checkout@v4

              - name: Set up JDK 17
                uses: actions/setup-java@v4
                with:
                  distribution: temurin
                  java-version: '17'

              - name: Set up Gradle
                uses: gradle/actions/setup-gradle@v4

              - name: Make Gradle wrapper executable
                run: chmod +x ./gradlew

              - name: Assemble debug APK
                run: ./gradlew --no-daemon assembleDebug

              - name: Upload APK artifact
                uses: actions/upload-artifact@v4
                with:
                  name: ${'$'}{{ github.event.repository.name }}-debug-apk
                  path: '**/build/outputs/apk/**/*.apk'
                  if-no-files-found: error
                  retention-days: 14
    """.trimIndent() + "\n"
}
package com.fritz.gilomonitor.github

/**
 * Produces a conservative, repository-local GitHub Actions workflow for a
 * conventional Android Gradle project. The workflow only builds a debug APK;
 * it does not publish releases, upload source code, or request extra secrets.
 */
object AndroidBuildWorkflowGenerator {
    const val PATH = ".github/workflows/gitmon-android-build.yml"

    fun gradleDebugApkWorkflow(): String = """
        name: GitMon Android APK

        on:
          workflow_dispatch:

        permissions:
          contents: read

        concurrency:
          group: gitmon-android-${'$'}{{ github.repository }}-${'$'}{{ github.ref }}
          cancel-in-progress: false

        jobs:
          build:
            name: Build Android APK
            runs-on: ubuntu-latest
            timeout-minutes: 30
            steps:
              - name: Checkout source
                uses: actions/checkout@v4

              - name: Set up JDK 17
                uses: actions/setup-java@v4
                with:
                  distribution: temurin
                  java-version: '17'

              - name: Set up Gradle
                uses: gradle/actions/setup-gradle@v4
                with:
                  gradle-version: '8.11.1'

              - name: Assemble an Android APK
                shell: bash
                run: |
                  set -euo pipefail
                  if [[ -x ./gradlew ]]; then
                    GRADLE=(./gradlew --no-daemon)
                  elif [[ -f ./gradlew ]]; then
                    chmod +x ./gradlew
                    GRADLE=(./gradlew --no-daemon)
                  else
                    GRADLE=(gradle --no-daemon)
                  fi

                  TASKS="${'$'}(${'$'}{GRADLE[@]} tasks --all --console=plain)"
                  if grep -Eq '(^|[[:space:]:])assembleDebug([[:space:]]|$)' <<< "${'$'}TASKS"; then
                    "${'$'}{GRADLE[@]}" assembleDebug
                  elif grep -Eq '(^|[[:space:]:])assembleRelease([[:space:]]|$)' <<< "${'$'}TASKS"; then
                    "${'$'}{GRADLE[@]}" assembleRelease
                  else
                    echo "No assembleDebug or assembleRelease task was found."
                    exit 1
                  fi

              - name: Upload APK artifact
                uses: actions/upload-artifact@v4
                with:
                  name: ${'$'}{{ github.event.repository.name }}-debug-apk
                  path: '**/build/outputs/apk/**/*.apk'
                  if-no-files-found: error
                  retention-days: 14
    """.trimIndent() + "\n"
}
