# NOVA AI — Feature status

Legend:
- ✅ **Implemented:** code complete, compiled, with unit tests where the logic is testable on the JVM.
- 🟡 **Partial:** works, with the stated gaps.
- 🔑 **Needs credentials:** needs the user's own API key or OAuth app.
- 🔐 **Needs permissions:** needs a runtime permission or special access that the user grants.
- ⛔ **Restricted by Android:** not possible, or only partly possible, for third-party apps.
- ❌ **Not implemented.**

None of the features below has been verified on a physical phone (see TEST_REPORT.md).

## Screens (24, all wired to real logic)

| # | Screen | Status |
|---|---|---|
| 1 | Welcome / onboarding (language, name, basic permissions) | ✅ |
| 2 | AI voice conversation (home: sphere, greeting, mic, quick actions, emergency stop) | ✅ 🔐 mic |
| 3 | Text conversation (persistent history) | ✅ |
| 4 | Personal dashboard (tasks, unread, today's events, reminders, storage, gallery stats, daily summary) | ✅ |
| 5 | Agent management (enable/disable agents, tool list) | ✅ |
| 6 | NOVA LIVE (start, pause, stop, route, last heard/spoken) | ✅ 🔐 mic, ⛔ see limitations |
| 7 | Notification center (priorities, filters, reply, open, mark read) | ✅ 🔐 notification access |
| 8 | WhatsApp assistant (chats from notifications, reply) | 🟡 ⛔ notifications only |
| 9 | Email (Gmail/Outlook connect, search, important filter, read, reply, compose, draft, attachments) | ✅ 🔑 |
| 10 | Phone & contacts (Hebrew search, ambiguity warning, call, missed calls) | ✅ 🔐 |
| 11 | Storage analysis (volume, by type, duplicates, old downloads, screenshots, APKs, large files, SAF folders) | ✅ 🔐 |
| 12 | Duplicate photos (exact SHA-256 + similar perceptual hash, thumbnails, keep recommendation) | ✅ 🔐 |
| 13 | Duplicate files (exact, keep original) | ✅ 🔐 |
| 14 | Gallery organization (screenshots, blurry, large videos, savings) | ✅ 🔐 |
| 15 | Document management (folder pick, editable structure, OCR analysis, organize, undo) | ✅ 🔐 SAF |
| 16 | Calendar & reminders (7-day view, create event with RRULE/attendees, exact/approximate reminders) | ✅ 🔐 |
| 17 | Automation builder (Hebrew description → preview → create, enable, run now, delete, history) | ✅ |
| 18 | Active tasks (live steps, cancel) | ✅ |
| 19 | Task execution history (status, steps, results) | ✅ |
| 20 | Personal memory (add/edit/delete, categories, JSON export, delete all) | ✅ |
| 21 | Security & permissions (emergency stop, approval mode, biometrics, permission status, audit log) | ✅ |
| 22 | Bluetooth & audio (route, mic preference, barge-in, resume after call, voice, rate, pitch, test) | ✅ |
| 23 | AI providers (Anthropic/OpenAI/Gemini/xAI/custom, model, key, test connection, effort, data sharing) | ✅ 🔑 |
| 24 | Application settings (name, language, theme, operating mode, quiet hours, important apps/contacts/family) | ✅ |

## Agents and tools

| Agent | Tools | Status |
|---|---|---|
| CORE | orchestrator, `get_task_status`, `cancel_task`, `request_user_approval`, `create_automation` | ✅ |
| PHONE | `search_contacts`, `initiate_phone_call` (precheck disambiguation, approval, Telecom placeCall or dialer fallback) | ✅ 🔐 |
| CONNECT | `read_notifications`, `reply_to_notification` (RemoteInput; verified vs submitted), `open_notification_app` | ✅ 🔐 |
| MAIL | `search_emails`, `draft_email`, `send_email` (verified via Sent), `save_email_attachments` | ✅ 🔑 |
| FILES | `scan_storage`, `find_duplicate_files`, `classify_documents`, `organize_documents`, `create_folder`, `rename_file`, `move_file`, `request_file_deletion` | ✅ 🔐 |
| GALLERY | `find_duplicate_photos`, `find_similar_photos` | ✅ 🔐 |
| CLEAN | storage analysis, cleanup selections (duplicates, old downloads, screenshots, blurry, APKs) through `request_file_deletion` | ✅ |
| CALENDAR | `get_calendar_events`, `create_calendar_event` (conflicts, RRULE, attendees), `create_reminder`, `generate_daily_summary` | ✅ 🔐 |
| MEMORY | `remember_fact` (refuses secrets), memory screen | ✅ |
| SECURITY | policy engine, approvals, biometrics, audit, emergency stop | ✅ |

## Main capabilities

| Capability | Status | Notes |
|---|---|---|
| Hebrew UI, full RTL, Hebrew TTS/STT, Hebrew notifications | ✅ | TTS/STT need a Hebrew voice and recognizer installed (Google or Samsung). |
| English as secondary language | ✅ | Switch it in Settings. |
| Animated sphere with 10 states (idle, listening, speaking, thinking, planning, executing, waiting for approval, completed, error, offline) | ✅ | Reacts to the real audio level. |
| Light and dark themes | ✅ | |
| "NOVA, תעשי לי סדר בכל הטלפון": analyze → report → plan → approval → execute → verify | ✅ | Real counts and sizes from MediaStore/SAF scans. Deletion runs only after NOVA approval **and** the system dialog. |
| Hebrew contact recognition (prefixes ל/ו/ב…, typos, אייל↔Eyal, duplicate names → asks which) | ✅ | |
| Notification priorities (urgent/important/normal/silent/ignored) and modes (quiet hours, work, driving, family, night, privacy) | ✅ | |
| OCR Hebrew + English, document classification, meaningful names, folder structure (customizable), undo | ✅ | Tesseract on device. PDFs with a text layer are read directly. |
| Exact duplicates (SHA-256) and similar photos (dHash + aHash), blur detection, keep recommendation | ✅ | Similar ≠ identical. The UI asks the user to review. |
| Automations (trigger, conditions, actions, approval policy, history, enable/disable, errors) | ✅ | Exact vs approximate scheduling is stated in the UI. |
| Operating modes: Personal, Work, Driving, Family, Night, Cleaning, Autonomous, Privacy | ✅ | |
| Provider-independent AI with offline fallback | ✅ 🔑 | Without a provider or network, the local command engine answers. |
| Default assistant role, launcher shortcuts, Quick Settings tile, persistent LIVE notification controls | ✅ | The user assigns the assistant role in system settings. |
| Bluetooth headset routing, pause during calls, resume | ✅ 🔐 | |
| Screen-off continuous listening | 🟡 ⛔ | Works only while LIVE runs as a foreground service that was started from the foreground. |
| Realtime speech-to-speech streaming (provider audio APIs) | ❌ | Device STT plus TTS is used instead (see ARCHITECTURE.md). |
| Signed release build | 🟡 | The AAB/APK release build is produced **unsigned**. Signing needs your keystore. |
