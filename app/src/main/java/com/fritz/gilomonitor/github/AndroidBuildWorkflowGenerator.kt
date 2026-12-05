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
            inputs:
              build_type:
                description: Android build variant
                required: true
                default: debug
                type: choice
                options:
                  - debug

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
