# Standalone Foliate consumer

This independent Gradle build shares the repository wrapper, dependency catalog and public-domain Alice EPUB. It has no project dependency on either library. Its exclusive Maven repository prevents a missing Foliate variant from resolving silently from Central.

- `headless` uses core, its controller and a custom navigation row.
- `turnkey` uses Compose and relies on transitive core. It also compiles the beta01 toolbar call without a read-aloud callback.

## Run locally

Use JDK 21, Android SDK 37 and Xcode with the iOS 18.5 or newer simulator SDK. From the repository root:

```sh
repo=$(mktemp -d)
version=0.1.0-beta02
./gradlew "-Dmaven.repo.local=$repo" "-PVERSION_NAME=$version" publishToMavenLocal
bash verification/consumer/verify.sh "$repo" "$version"
```

The script fetches the published beta01 libraries from Maven Central into a separate directory, verifies artifact hashes against Gradle metadata and compiles both callers against that baseline. It then builds the same sources against the candidate. The API check compares public JVM declarations and descriptors with `javap`, excluding implementation helpers and compiler-generated classes, and compares Kotlin/Native ABI dumps for both Apple targets. Additions are allowed. This complements the library ABI checks.

Release APKs use the debug signing key for local installation, optimized R8 defaults and no app-specific keep rules. The simulator app builder links each static framework with the Swift host and copies the resources resolved by that consumer. The package check compares the final engine files and EPUB with the source files and inspects R8 reports.

## Runtime checks

Each module writes `build/outputs/apk/release/<module>-release.apk` and `build/outputs/simulator/<module>.app`. These checks stop at packaging. On Android and an Apple silicon simulator, open each app, verify Alice renders, change pages, check reader controls and close the book. Confirm the headless chapter label follows navigation and the turnkey reader supports search and read-aloud. Record results in the release plan.
