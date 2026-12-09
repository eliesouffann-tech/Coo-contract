# NOVA AI — Build report

Date: 2026-12-09 (UTC) · Build host: Linux container (no device or emulator attached)

## Toolchain

| Component | Version |
|---|---|
| JDK | 21 (bytecode target 17) |
| Gradle wrapper | 8.14.3 |
| Android Gradle Plugin | 8.13.2 |
| Kotlin / KSP | 2.2.21 / 2.2.21-2.0.5 |
| compileSdk / targetSdk / minSdk | 36 / 36 / 31 |
| Build tools | 36.0.0 |
| Compose BOM | 2025.10.00 |

## Commands run and their results

```
./gradlew clean testDebugUnitTest lintDebug assembleDebug -Pnova.jvmOnlyTests   → BUILD SUCCESSFUL (2m 21s)
./gradlew bundleRelease                                                          → BUILD SUCCESSFUL (1m 56s)
./gradlew assembleRelease                                                        → BUILD SUCCESSFUL (R8 minify + resource shrink)
./gradlew testDebugUnitTest            (full suite incl. Robolectric)            → FAILED to resolve dependencies:
      HTTP 429 Too Many Requests from repo.maven.apache.org for
      org.robolectric:nativeruntime-dist-compat:1.0.18 (environment rate limit, not a code error)
```

- `-Pnova.jvmOnlyTests` skips only the two Robolectric test classes (see TEST_REPORT.md), because their
  runtime jars could not be downloaded here. CI (`.github/workflows/nova-ai-android.yml`) runs without
  the flag.
- Lint: **0 errors**, 34 warnings, 1 hint (`app/build/reports/lint-results-debug.html`).

### Errors fixed during the build

- Kotlin: "Returns are prohibited in functions with expression body" (`SaveEmailAttachmentsTool`) → converted to a block body.
- Gradle: no Java 17 toolchain available → `compilerOptions.jvmTarget = 17` on JDK 21.
- Lint NewApi (would crash on Android 12/13): `Intent.getParcelableExtra(String, Class)` → `IntentCompat`;
  `PackageManager.ApplicationInfoFlags` → SDK gate; `TileService.startActivityAndCollapse(PendingIntent)` → SDK gate.
- Lint MissingPermission (Bluetooth device class) → explicit check; MissingTranslation → English strings added.
- Lint UnsafeProtectedBroadcastReceiver → `BootReceiver` checks the action.

## Outputs (`dist/`)

| File | Size (bytes) | Notes |
|---|---|---|
| `NOVA_AI_v1.0.apk` | 96,743,823 | Copy of `app/build/outputs/apk/debug/app-debug.apk`. **Debug build, installable.** ABIs arm64-v8a, armeabi-v7a, x86_64. Includes Tesseract heb+eng data. |
| `NOVA_AI_v1.0-release-unsigned.aab` | 18,012,817 | `bundleRelease` (R8-minified). **Unsigned.** Sign it with your upload key before uploading to Play. Not run on a device. |
| `NOVA_AI_Source.zip` | see SHA256SUMS.txt | Source tree (`nova-ai/` and the CI workflow), without build outputs or `local.properties` |
| `SHA256SUMS.txt` | — | SHA-256 checksums of the files above |

The binaries (`.apk`, `.aab`, `.zip`) are not committed to git, because they are too large for a source
repository. Only `SHA256SUMS.txt` is tracked. The APK was delivered directly, and the CI workflow
publishes a fresh `NOVA_AI_v1.0` artifact on every run. Rebuilt artifacts have different checksums,
because the debug signing key and timestamps differ per machine.

### APK verification (`apksigner verify --verbose --print-certs`)

```
Verifies
Verified using v2 scheme (APK Signature Scheme v2): true
Number of signers: 1
Signer #1 certificate DN: C=US, O=Android, CN=Android Debug
Signer #1 certificate SHA-256 digest: 015da56760df12f3a8929e60f93d98bbd8427347eedfc2a246c6ca29e9bb7603
Signer #1 certificate SHA-1 digest: 3a8911c687b67e413bdca3502f50d6c8873ddff7
```

The debug key is specific to this build machine. If you register Gmail OAuth with this SHA-1, it works
only for this exact APK. Rebuilding on another machine produces a different debug key.

### `aapt2 dump badging`

```
package: name='com.nova.ai' versionCode='1' versionName='1.0.0'
minSdkVersion:'31'   targetSdkVersion:'36'
application-label:'NOVA AI'   launchable-activity: com.nova.ai.MainActivity
native-code: 'arm64-v8a' 'armeabi-v7a' 'x86_64'
```

## Not done

- No installation on a device or emulator, and no runtime smoke test. The APK has **not** been launched.
- The release build is not signed (no keystore is available, and none should be invented).
