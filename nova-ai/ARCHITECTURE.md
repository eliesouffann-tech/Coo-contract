# NOVA AI — Architecture

## Stack

Kotlin 2.2 · Jetpack Compose (Material 3) · MVVM · Hilt · Coroutines/StateFlow · Room · DataStore ·
WorkManager · OkHttp + kotlinx.serialization · Android Keystore · BiometricPrompt · MediaStore · Storage
Access Framework · Contacts Provider · CalendarContract · Telecom · NotificationListenerService +
RemoteInput · VoiceInteractionService · foreground service (microphone) · AudioManager communication
devices (Bluetooth) · Tesseract (Hebrew + English OCR).

minSdk 31 (Android 12) · target/compileSdk 36 · package `com.nova.ai`.

## Decisions (made autonomously, documented here)

| Decision | Reason |
|---|---|
| **A single Gradle module with package-level layers** (`data`, `security`, `tools`, `agents`, `ui` …) | It keeps the build simple and fast in CI, while the layers stay separated by package and interfaces (`PermissionChecker`, `AuditSink`, `ApprovalGateway`, `StepRecorder`, `AIProvider`, `EmailClient`). This is what makes the pipeline unit-testable with fakes. |
| **Raw HTTPS (OkHttp) for every AI vendor** instead of a vendor SDK | One transport and one JSON model behind the common `AIProvider` interface. Adapters: Anthropic Messages API, OpenAI-compatible chat completions (OpenAI, xAI, and any custom/local/proxy endpoint), and Gemini `generateContent`. |
| **No embedded keys** | Users enter their own key. It is encrypted with an AES-256-GCM key in Android Keystore (`SecureCredentialStore`). The **CUSTOM** provider points at a user-run backend proxy, so a key never needs to be on the phone at all. |
| **Tesseract (tessdata_fast `heb` + `eng`) for OCR** | ML Kit text recognition has no Hebrew. Tesseract's Hebrew model is verified and runs offline. |
| **Bilingual strings inline (`tr(he, en)` / `t(he, en)`)** instead of XML string resources | The language is an in-app setting that must switch instantly and also drive TTS, notifications and agent replies from non-UI code. A single global `Lang` state handles all of these. Manifest labels still use `values/` (Hebrew) and `values-en/`. |
| **Device speech recognition + TTS**, not realtime speech-to-speech streaming | Available offline and on every device, with no audio sent to a third party unless the user's recognizer does so. Replies are spoken in sentence chunks, so speech starts quickly and can be interrupted. |
| **Local Hebrew command engine** (`LocalIntentParser`) in front of the AI | The core commands work offline and without a provider. The AI is used for free-form requests and multi-step planning. |

## Layers and packages

```
ui/            Compose screens (24), theme, sphere/waveform, ViewModels (Hilt), approval dialog
agents/        Orchestrator (NOVA CORE), LocalIntentParser, TaskManager, AgentState (sphere state)
tools/         NovaTool contract, ToolRegistry, ToolExecutor (single choke point), 28 tools by agent
security/      SecurityPolicyEngine, ApprovalManager, PromptInjectionGuard, SensitiveContentFilter,
               SecureCredentialStore (Keystore), BiometricGate, PermissionCatalog, AuditLogger, EmergencyStop
ai/            AIProvider + Anthropic / OpenAI-compatible / Gemini adapters, ProviderFactory
contacts/      ContactMatcher (Hebrew prefixes, typos, Hebrew↔Latin phonetics, ambiguity), repository, calls
notifications/ NovaNotificationListener, NotificationParser (MessagingStyle), NotificationClassifier, NotificationHub
email/         GmailClient (Google Identity AuthorizationClient), OutlookClient (Graph, PKCE), EmailRepository
storage/       MediaStore + SAF scanners, DuplicateFinder (size → head SHA-256 → full SHA-256), CleanupAnalyzer,
               DeletionCoordinator (MediaStore trash request + verification + restore)
gallery/       ImageAnalysis (dHash/aHash, Laplacian blur), SimilarityGrouper, GalleryRepository
documents/     TextExtractor (PDF text → PdfRenderer + OCR, DOCX/XLSX/PPTX/ODT), OcrEngine (Tesseract),
               DocumentClassifier (Hebrew/English), FilenameGenerator, FileOrganizer (logged + undo), DocumentService
calendar/      CalendarRepository (+ conflicts), ReminderScheduler (exact AlarmManager vs approximate WorkManager)
memory/        MemoryRepository (inspect / edit / export JSON / delete)
automation/    AutomationModels, AutomationParser (Hebrew), AutomationEngine (WorkManager / alarms, history),
               Boot / Bluetooth / alarm receivers
voice/         SpeechEngine, TtsEngine, AudioRouter (Bluetooth + audio focus), EnergyVad, NovaLiveService
assistant/     VoiceInteractionService / Session / RecognitionService (delegating), Quick Settings tile
data/          Room database (tasks, steps, audit, memory, automations + runs, notifications, file ops,
               reminders, conversation) and DataStore settings
```

## Agents

NOVA CORE (`Orchestrator`) receives each request (voice, text, assistant gesture, shortcut or tile),
creates a task, and then does one of two things:

1. **Local engine:** for recognized Hebrew/English commands, it runs a fixed plan of tool calls.
2. **AI loop:** for anything else, when a provider is configured and online. The loop runs at most 8 steps.
   The model sees only the enabled agents' tool schemas, plus the memory digest and safety rules in the
   system prompt.

The specialized agents (PHONE, CONNECT, MAIL, FILES, GALLERY, CLEAN, CALENDAR, MEMORY, SECURITY) are
**sets of typed tools** registered in the `ToolRegistry`, each tagged with its `AgentId`. You can disable an
agent in the Agents screen. A disabled agent's tools are hidden from the model and refused by the executor.

## The tool pipeline

Every action goes through `ToolExecutor.execute`, whatever its origin: a button tap (`USER_DIRECT`), a
model decision (`AI_PLANNED`) or an automation (`AUTOMATION`). The steps run in this order:

```
lookup → JSON-schema validation (required fields, types, no unknown fields) → tool.validate
→ agent enabled → network required? → runtime permissions + special access
→ tool.precheck (e.g. resolve "אייל" → two contacts → ask which, before any approval)
→ SecurityPolicyEngine.evaluate (risk × origin × approval mode × operating mode × taint × emergency stop)
→ ApprovalManager (screen / voice / biometric) → execute with timeout → step record + audit log
```

Tool results carry `status` (SUCCESS / SUBMITTED / PARTIAL / FAILED / DENIED / NEEDS_USER_ACTION /
CANCELLED / INVALID) and a `verified` flag. Replies to a WhatsApp notification are reported as **sent**
only when the app updates the notification with the reply (verified). Otherwise they are reported as
**submitted**. Emails are verified by finding them in the Sent folder. Deletions are verified by
re-querying MediaStore.

## Security model

- **Risk levels:** READ_ONLY, LOW, MEDIUM, HIGH (external effect: send or call) and CRITICAL (destructive:
  delete).
- **Approval rules:**
  - CRITICAL always needs approval.
  - HIGH always needs approval, except an automation the user explicitly pre-approved, running in
    pre-approved/autonomous mode with untainted input.
  - `send_email`, `initiate_phone_call` and `request_file_deletion` can **never** be pre-approved.
- **Prompt-injection defence:** emails, notifications and document text returned by tools are marked
  `untrusted` and wrapped in `<untrusted_data>` tags that cannot be escaped. Once untrusted data enters the
  task, it is **tainted**. From then on every MEDIUM or higher action needs explicit approval, and HIGH
  actions can also require biometrics. The model cannot clear the taint.
- **No shell, no root, no hidden APIs, no Accessibility automation.** The model can only call the typed
  tools in the registry.
- **Sensitive content:** OTPs, verification codes, passwords and card numbers are detected. They are
  redacted from what is sent to the model, never read aloud and never stored in memory.
- **Deletion:** files go to the MediaStore trash (restorable). Android's system confirmation dialog is
  always shown, on top of NOVA's own approval.
- **Data:** stored only on the device. `allowBackup=false`, and data-extraction rules exclude everything.
  Cleartext traffic is allowed only to localhost (for local models). Notification history is pruned after
  30 days and the audit log after 180 days.
- **Emergency stop:** a persistent flag plus an event bus. It cancels jobs, rejects approvals, stops LIVE,
  and the policy then denies every non-read-only tool until the user releases it.

## Voice

- **One-shot voice:** `SpeechEngine` uses the device's real recognizer, chosen explicitly so that NOVA's
  own delegating RecognitionService is never selected. Language is he-IL or en-US. The orchestrator runs,
  then `TtsEngine` speaks the reply in sentence chunks.
- **NOVA LIVE:** a foreground service with type `microphone`. It loops listen → handle → speak. It uses an
  energy VAD for barge-in, Bluetooth communication-device routing, audio focus, call-state pausing,
  headset media-button control, notification announcements filtered by the classifier, and a persistent
  notification with Pause and Stop controls.

## Automations

`AutomationParser` turns Hebrew sentences into an `AutomationSpec`: a trigger (daily/weekly time,
notification, headset, new document), conditions (modes, time window), actions (tool calls or internal
actions) and a policy (pre-approved, exact). `AutomationEngine` schedules them in one of two ways:

- **Exact** `AlarmManager` alarms, when the user granted exact alarms and asked for exact timing.
- **Approximate** WorkManager work otherwise. The UI states which one applies.

Every run is recorded with its status, and failures are logged. Automation runs go through the same
pipeline with origin `AUTOMATION`.
