# NOVA AI — Limitations (honest list)

## Not verified on a device

The app was compiled, unit-tested on the JVM (including Robolectric where noted in TEST_REPORT.md) and
linted in a Linux build environment. **No physical device or emulator run was done**, including on the
Samsung Galaxy S25 Ultra (SM-S938B), One UI, or Bluetooth headsets. Behaviour that depends on the device
has not been observed in practice. That includes speech recognizer quality, Samsung battery
optimisation, OEM notification formats, Bluetooth SCO/LE audio routing and RemoteInput verification.

## Restricted by Android (no third-party app can do these)

- **WhatsApp:** no access to WhatsApp's private database or full chat history. NOVA sees only messages that
  arrive as notifications after notification access is granted. It replies through the notification's reply
  action. If WhatsApp does not update the notification afterwards, NOVA reports the reply as "submitted" and
  not as "sent".
- **Other apps' caches and private storage:** they cannot be read or cleared. Cleanup covers shared media
  (MediaStore) and the folders the user selects through the system picker (SAF).
- **Deleting media:** Android requires its own confirmation dialog (`MediaStore.createTrashRequest`).
  Items go to the system trash (restorable for about 30 days), not permanent deletion.
- **Starting the microphone from the background** is forbidden since Android 14. NOVA LIVE must be started
  while NOVA is visible: from the app, the Quick Settings tile (opens NOVA) or an automation suggestion
  (opens NOVA). Once started, it keeps listening with the screen off as a foreground service, with a
  persistent notification and the system mic indicator.
- **Default assistant role** cannot be granted programmatically. NOVA opens the system "Default apps"
  screen, and the user selects it there.
- **Exact alarms** need the user to allow "Alarms & reminders". Without it, reminders and automations are
  approximate (WorkManager, up to roughly 15 minutes late). The UI says which mode is active.
- **Phone calls:** with `CALL_PHONE`, NOVA places the call through Telecom after approval. Without it, it
  opens the dialer with the number filled in.
- No root, hidden APIs, Accessibility-service automation or security bypasses are used.

## Depends on the user's credentials

- **AI provider:** you need your own key, or a proxy or local endpoint you run yourself. No key is bundled.
  Network errors and provider errors are reported, and NOVA falls back to the local command engine.
- **Gmail:** needs an Android OAuth client in Google Cloud registered with the package name and the SHA-1
  of the APK's signing certificate. The debug APK is signed with a debug key, so the SHA-1 you register must
  be that key's SHA-1, or you must rebuild with your own key.
- **Outlook:** needs your Microsoft Entra app Client ID (public client, redirect `com.nova.ai://oauth/microsoft`).

## Known gaps in this version

- **Voice:** conversation uses the device recognizer plus TTS. Provider realtime audio streaming is not
  implemented, so latency depends on the recognizer.
- **Barge-in:** an energy-based VAD is used. On the loudspeaker without echo cancellation, NOVA's own voice
  may trigger it, so it is off by default.
- **Gemini:** thought signatures for multi-turn function calling are not replayed. Long tool chains may
  work better with the Anthropic or OpenAI adapters.
- **Hebrew command engine (offline):** it covers the documented command families (calls, messages, email,
  cleanup, documents, reminders, calendar, summaries, automations, memory, LIVE). Free-form requests need an
  AI provider.
- **Document classification:** keyword-based. Scanned documents with poor image quality may OCR badly
  (Tesseract `tessdata_fast` models).
- **Similar photos:** detected by perceptual hash. Visually similar but meaningful photos can be grouped,
  so NOVA never deletes them without review and approval.
- **Release build:** unsigned. The debug APK is the installable deliverable.
- **APK size:** about 97 MB (debug, three ABIs plus OCR language data). The release AAB is about 18 MB
  before Play splits.
