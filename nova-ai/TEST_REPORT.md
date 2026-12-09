# NOVA AI — Test report

Date: 2026-12-09 · Environment: Linux build container, JDK 21, Android SDK 36, Gradle 8.14.3, AGP 8.13.2.

## Summary

| Suite | Tests | Result | Executed here? |
|---|---|---|---|
| JVM unit tests (15 classes) | 89 | **89 passed, 0 failed** | ✅ yes |
| Robolectric tests (JVM-simulated Android, SDK 35): Room DB (`data/DatabaseTest`, 5) and Compose RTL/UI (`ui/RtlUiTest`, 4) | 9 | **9 passed, 0 failed** | ✅ yes |
| **Total `./gradlew testDebugUnitTest`** | **98** | **98 passed, 0 failed** | ✅ |
| Android lint (`lintDebug`, abortOnError) | — | **0 errors**, 34 warnings (mostly "use KTX extension"), 1 hint | ✅ yes |
| Instrumented tests on an emulator or device | — | — | ❌ none. No emulator or device was available. |
| **Physical device testing** (Samsung SM-S938B or any other) | — | — | ❌ **not performed** |

Note: Robolectric's runtime jars were throttled by Maven Central (HTTP 429) for most of the session. In
the meantime the JVM tests ran with `-Pnova.jvmOnlyTests`. Once the throttling stopped, the full suite
(98 tests) was run without the flag and passed.

The Robolectric UI tests check that Hebrew switches layout direction to RTL (the first child of a Row is
placed on the right), that English is LTR, that the sphere renders with an accessible label, and that
limitation notes are visible. The DB tests check task, step, cancel, memory upsert, notification pruning
and file-operation undo flags on an in-memory Room database.

## What the JVM tests cover

| Area | Test class | What is verified |
|---|---|---|
| Hebrew text | `HebrewTextTest` | niqqud/punctuation normalization keeps final letters, prefix stems (ל/ו…), similarity with final-letter folding, Hebrew↔Latin phonetic skeleton (אייל=Eyal, יוסי=Yossi, שירן=Shiran) |
| Hebrew numbers and time | `HebrewNumbersAndTimeTest` | number words (שתיים, אחת עשרה, עשרים וחמש), "בעוד עשר דקות / חצי שעה / שעתיים / 3 ימים", מחר/מחרתיים/היום, "בשמונה וחצי בערב", "בשעה 14:15", "ביום ראשון בעשר בבוקר", afternoon default, roll-over |
| Contacts | `ContactMatcherTest` | "לאמא" resolves to אמא; **duplicate names** (two contacts named אייל) are reported as ambiguous; the full name disambiguates; "לאה" is not stripped to "אה"; Hebrew to Latin transliteration; **contact not found**; דני vs דנה |
| Intent parsing | `LocalIntentParserTest` | calls, yes/no/stop, "תעשי לי סדר בכל הטלפון", duplicates, documents, storage, reminders, calendar, messaging, email, automations, greeting, LIVE, unknown |
| Security policy | `SecurityPolicyTest` | read-only always allowed; emergency stop; manual vs assisted; **tainted (prompt-injection) context forces approval**; HIGH always approval; pre-approved automation limits; send/call/delete never pre-approvable; biometrics |
| Content guards | `ContentGuardsTest` | Hebrew and English injection detection; the `<untrusted_data>` wrapper cannot be escaped; OTP, code and card detection and redaction |
| Approvals | `ApprovalManagerTest` | screen approval; voice cannot approve biometric-required requests; reject-all; timeout |
| Tool pipeline | `ToolExecutorTest` | unknown tool; schema validation (missing, unknown and mistyped fields); **permission denied**; **rejected approval never executes**; approved execution with audit; emergency stop; **offline**; disabled agent; **exceptions, SecurityException, timeouts**; taint in assisted mode; precheck before approval |
| Storage | `StorageTest` | exact duplicates by content (same size and head but different tail are **not** duplicates); camera original kept; unreadable files skipped (**storage restricted**); SHA-256 vector; cleanup candidates and savings; kind detection |
| Gallery | `ImageAnalysisTest` | perceptual hash near-identical vs different; blur (Laplacian variance); grouping and keep recommendation; luminance |
| Documents | `DocumentClassifierTest` | Hebrew invoice with date, insurance, medical, contracts, work, studies, unclassified; user folder restriction; filename generation with collisions; sanitization; DOCX text extraction |
| Automations | `AutomationTest` | the five example Hebrew automations from the spec; evening summary; unparseable input; next-run computation (daily and weekly); spec JSON round trip |
| Notifications | `NotificationClassifierTest` | important app/contact; urgent; ignored app; quiet hours (incl. overnight window); driving, night, family and work modes; sensitive OTP never announced; privacy mode |
| AI providers | `ProvidersTest` (MockWebServer) | Anthropic body, headers and grouped tool results, refusal and HTTP 429 handling, raw assistant replay; OpenAI-compatible tools and parsing; keyless local endpoint; Gemini path, header, function call and safety refusal (**AI unavailable** paths) |
| Voice and email helpers | `VoiceUtilsTest` | TTS sentence chunking; energy VAD; PKCE (RFC 7636 test vector); MIME with Hebrew subject |

## Bugs found by the tests and fixed

1. **Hebrew final letters:** normalization converted ם/ן/ך/ף/ץ to their regular forms, so literals such as "היום", "שתיים" and "ראשון" never matched. Fix: `normalize` keeps final letters, and only fuzzy similarity folds them.
2. **`\b` is ASCII-only in `java.util.regex`:** Hebrew greetings, stop words and filler words never matched. Fix: Unicode-aware lookarounds.
3. **"אייל לוי" reported as ambiguous** because the first-name-only fallback scored like a full match. Fix: weighted query variants.
4. **"14:15" lost its minutes** because normalization strips `:`. Fix: a placeholder that survives normalization.

Lint also found API-level crashes on Android 12/13 (`getParcelableExtra(Class)`, `ApplicationInfoFlags`, `startActivityAndCollapse(PendingIntent)`) and an unchecked Bluetooth permission. All were fixed with version gates or compat APIs.

## Scenario coverage

| Scenario | Covered by |
|---|---|
| Offline | `ToolExecutorTest.offlineRefusesNetworkTools`; the orchestrator falls back to the local engine (code path, not tested on a device) |
| AI unavailable | `ProvidersTest` (HTTP 429/refusal); `SettingsViewModel.testProvider` reports real errors |
| Permission denied | `ToolExecutorTest.permissionDeniedNeedsUserAction`, `exceptionsAndTimeoutsBecomeFailures` (SecurityException) |
| Bluetooth disconnected | `AudioRouter` device callbacks (code path; **not tested**, needs a device) |
| Storage restricted | `StorageTest.unreadableFilesAreSkipped` |
| Contact not found / duplicate names | `ContactMatcherTest` |
| File operation failure | `ToolExecutorTest.exceptionsAndTimeoutsBecomeFailures` |
| Automation interrupted | cancellation propagates through `ToolExecutor` (CancellationException is re-thrown); run history records the failure (code path, **not tested** under WorkManager) |
