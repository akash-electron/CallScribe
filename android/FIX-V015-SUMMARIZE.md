# v0.1.5: Summarize recordings on the phone, delete from the list, auto-summarize rules

Owner request, 14 Dec 2026: every recorded call gets a **Summarize** option that listens to the audio and writes a summary;
recordings can be **deleted**; Settings decide **whose calls are summarized automatically**.

## Product decisions (owner approved)

- **Audio never leaves the phone.** Speech to text always runs on the device (whisper.cpp).
- **Summary engine, in this order of preference:**
  1. **Offline (default):** a small open-weight LLM on the device (llama.cpp, Qwen2.5 1.5B Instruct Q4_K_M, or Gemma 3 1B if quality is better for Hindi/Hinglish).
  2. **Cloud summary (optional, off by default):** the user enters their OWN OpenAI-compatible endpoint + API key
     (presets: Groq, OpenCode Go, Custom). Only the transcript TEXT is sent, never audio. Clear consent text:
     "The transcript of this call is sent to <host>. The audio stays on your phone."
     Key stored with the existing SecureStorage (Keystore). No key ever in the repo or APK.
     OpenCode Go preset: base `https://opencode.ai/inference/go/openai/v1`, `Authorization: Bearer <key>`,
     a real user agent `CallScribe-Android/<version>`, and an `x-opencode-session` header per summary job.
     Help text: "OpenCode Go is meant for coding agents; Groq's free tier suits call notes better."
  3. **Desktop (existing):** "Send for summary" to the paired Mac/PC stays as it is.
- Free / open-source only. Models are downloaded once, on Wi-Fi by default, only after the user taps Download
  (show size, free space check, resumable download, SHA-256 verify, delete-model button).
- The summary format matches the desktop's sections so the existing DetailScreen renders it:
  Title, Short summary, What I was asked to do, Action items with owner and deadline. Language follows the call (Hindi/English/Hinglish).

## Part 1: UI, settings, delete, engine plumbing, cloud client (no native code)

1. **Delete from the Calls list:** long-press enters multi-select (checkboxes, "N selected" top bar, Select all, Delete).
   One confirm dialog ("Delete N recordings? Audio, transcript and summary are removed."). Uses RecordingStore.delete.
   Disabled for an active/in-progress recording. Existing delete on DetailScreen stays.
2. **Summarize button on DetailScreen** (next to Share/Delete): states Idle / Queued / Transcribing x% / Summarizing / Done / Failed (Retry).
   If no engine is ready: a card that explains what is needed and opens Settings → Summary.
3. **Settings → Summary** (rename screen "Summary"; keep the Desktop connection section inside it):
   - Engine: Offline on phone (default) / Cloud with my key / Desktop only.
   - Offline models: status rows for "Speech model (whisper)" and "Summary model" with Download/Delete (wired in Part 2/3; in Part 1 show "Coming in the next update" disabled state behind a flag).
   - Cloud: preset picker (Groq / OpenCode Go / Custom), base URL, model name, API key (masked), Test button, consent text.
   - **Auto summarize after a call:** Off / All calls / Only selected contacts / All except selected contacts.
     "Only when charging" toggle (default on) and "Only on Wi-Fi" for cloud (default on).
   - Selected contacts list reuses the contact picker from Recording rules (ContactRule + matches()).
4. **Per-contact override** in Recording rules → contact detail: "Auto summarize: Default / Always / Never".
   Precedence: contact override > list mode > Off. Pure function `AutoSummaryRules.decide(caller, app): Boolean` with unit tests.
5. **Data model:** Recording gets `summaryState` (NONE, QUEUED, TRANSCRIBING, SUMMARIZING, DONE, FAILED), `summaryProgress`,
   `summaryEngine`, `title`. Keep `summary` / `transcript` fields and the desktop SUMMARIZED status working.
   Backward-compatible JSON decode (old saved recordings load fine).
6. **SummaryWorker (WorkManager, unique per recording id):** transcribe (Transcriber interface) → summarize (Summarizer interface) → save.
   Interfaces: `Transcriber { suspend fun transcribe(file, language, onProgress): String }`, `Summarizer { suspend fun summarize(transcript, meta): SummaryResult }`.
   Implementations in Part 1: `CloudSummarizer` (OpenAI-compatible /chat/completions, 60 s timeout, 2 retries with backoff on 429/5xx, transcript chunking for long calls then merge),
   `UnavailableTranscriber` (fails with a clear "speech model not installed" state).
   Constraints: charging/Wi-Fi as set; never runs during an active call. Auto-trigger from the place a recording is sealed, when AutoSummaryRules says yes.
7. Strings in English and Hindi (existing values-hi). Follow the current calm theme and components (AppCard, SettingsToggle, SettingsSection, MotionAlertDialog).
8. Tests: AutoSummaryRules, Recording JSON backward compat, CloudSummarizer request/response parsing + retry + chunk merge (MockWebServer if already available, else a fake HTTP layer), multi-select delete state.

## Part 2: on-device speech to text (whisper.cpp)

- [x] whisper.cpp `v1.9.6` (`96ec4d9823e9d0211944172da35f9f29134af990`, Gitee mirror), NDK `28.2.13676358`, CMake `3.22.1`, CPU only, arm64-v8a + x86_64. JNI wrapper `WhisperTranscriber`. Android workflows fetch the submodule.
- [x] Multilingual ggml downloads on request with Wi-Fi default, storage check, HTTP Range, notification, SHA-256 verification, atomic installation and deletion. Official Hugging Face LFS pointers and pins
  - [Base q5_1](https://huggingface.co/ggerganov/whisper.cpp/raw/main/ggml-base-q5_1.bin) (default, 59,707,625 bytes) `422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898`
  - [Small q5_1](https://huggingface.co/ggerganov/whisper.cpp/raw/main/ggml-small-q5_1.bin) (better accuracy, 190,085,487 bytes) `ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb`
- [x] Stream AndroidAudioDecoder output or the READY enhanced WAV through 16 kHz mono conversion and 30-second windows.
- [x] Auto / Hindi / English (Hinglish → auto), cancellable inference, worker progress and English/Hindi settings.
- [x] Save local transcripts for Offline and Desktop, or send transcript text to configured Cloud. The existing explicit Send for summary action still shares the recording with the paired desktop.
- [x] ModelStore, fake native transcription and SummaryWorker regression tests.

## Part 3: on-device summary (llama.cpp)

- llama.cpp via NDK (pinned tag), JNI `LlamaSummarizer`, GGUF Qwen2.5-1.5B-Instruct Q4_K_M (~1 GB) from the official HF repo, SHA-256 pinned.
- Prompt produces the four sections; long transcripts are chunk-summarized then merged. Cap threads to keep the phone cool; run only when charging by default.
- Benchmark on the owner's vivo: time per 5-minute call; if too slow, offer Gemma 3 1B / smaller quant.

## Out of scope
Desktop app changes, uploading audio anywhere, Play Integrity, paid APIs.
