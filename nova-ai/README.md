# NOVA AI — Android personal agent (Hebrew first)

NOVA is a native Android app (Kotlin, Jetpack Compose) that acts as a personal agent on the phone. You can
talk to it or type. It handles calls and contacts, WhatsApp/SMS/email notifications, Gmail and Outlook,
storage and gallery cleanup, Hebrew/English document OCR and filing, the calendar and reminders,
automations, and a continuous hands-free mode (NOVA LIVE). Hebrew is the default language, with full RTL
layout. English is also available.

> **Status:** compiled with the Android Gradle toolchain in a Linux build environment. **It has not been
> tested on a physical device**, including the target Samsung Galaxy S25 Ultra (SM-S938B). See
> [TEST_REPORT.md](TEST_REPORT.md) and [BUILD_REPORT.md](BUILD_REPORT.md) for what was actually run.

| Document | Contents |
|---|---|
| [ARCHITECTURE.md](ARCHITECTURE.md) | Modules, agents, the tool pipeline and the security model |
| [FEATURES.md](FEATURES.md) | Every feature and its status (implemented, partial, needs credentials, needs permissions, restricted by Android) |
| [LIMITATIONS.md](LIMITATIONS.md) | Honest list of what Android or third parties do not allow, and known gaps |
| [TEST_REPORT.md](TEST_REPORT.md) | Automated tests and their real results |
| [BUILD_REPORT.md](BUILD_REPORT.md) | Build commands, outputs, signatures and checksums |

## Install

1. Get `NOVA_AI_v1.0.apk`: it was delivered with this build, and the GitHub Actions artifact `NOVA_AI_v1.0` has one too. Copy it to the phone and open it. You must allow installs from that source.
   The APK is a **debug build**, signed with the Android debug key.
2. On first launch, choose a language and your name. The default name is "אליהו".
3. Grant permissions when NOVA asks. You can also grant them any time from **אבטחה והרשאות** (Security &
   permissions). Every permission screen explains why it is needed.
4. Optional: make NOVA the default digital assistant, so you can open it with a long press on the side key
   or the home button. Use **Security → Default digital assistant**, which opens the system "Default apps"
   screen.

## Optional connections (need your own credentials)

The APK contains no API keys or client secrets.

| Connection | What you need |
|---|---|
| AI provider (Anthropic, OpenAI, Gemini, xAI or an OpenAI-compatible endpoint/proxy/local model) | Your API key, entered in **ספקי AI** (AI providers). It is stored encrypted with Android Keystore (AES-256-GCM). Without a provider NOVA still works with its built-in Hebrew command engine. |
| Gmail | An **Android OAuth client** in your Google Cloud project for package `com.nova.ai` and the SHA-1 of the signing key. Enable the Gmail API. |
| Outlook / Microsoft 365 | An app registration in Microsoft Entra ID (public client, redirect URI `com.nova.ai://oauth/microsoft`, delegated `Mail.ReadWrite Mail.Send offline_access`). Paste its Client ID in the Email screen. |

## Build from source

Requirements: JDK 17 or newer (tested with JDK 21), and Android SDK platform 36 with build-tools 36.0.0.

```bash
cd nova-ai
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew clean testDebugUnitTest lintDebug assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew bundleRelease   # unsigned AAB: app/build/outputs/bundle/release/app-release.aab
```

CI: `.github/workflows/nova-ai-android.yml` in the repository root runs the tests, lint, the debug APK,
the release AAB, `apksigner verify` and SHA-256 checksums, then uploads them as artifacts.

## Using NOVA

- **Main screen:** tap the sphere or the microphone and speak, for example "תתקשרי לאמא",
  "תקריאי לי את ההודעות האחרונות בוואטסאפ", "מה יש לי מחר" or "NOVA, תעשי לי סדר בכל הטלפון".
- **Approvals:** every send, call, deletion or external invitation shows an approval dialog with the exact
  details. High-risk and destructive actions can also require biometrics. Deleting photos and files also
  goes through Android's own system trash confirmation.
- **Emergency stop:** the red button on the main screen. It cancels every task, rejects pending approvals,
  stops NOVA LIVE and blocks actions until you release it.
- **NOVA LIVE:** continuous conversation in a microphone foreground service. It routes audio to Bluetooth
  headsets, pauses during phone calls and announces important messages. Codes and passwords are never read
  aloud.
