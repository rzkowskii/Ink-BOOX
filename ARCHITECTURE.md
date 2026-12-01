# Ink architecture

Ink is a native Android notebook for the BOOX Tab Ultra C Pro. Everything you write is stored on the tablet, and the notebook works fully offline. AI is optional. The app can call a provider directly with your own key, or send pages to a small gateway that you run on your own Mac.

## 1. The parts

| Part | Folder | What it does |
| --- | --- | --- |
| Tablet app | `android/` | Kotlin and Jetpack Compose, package `com.neonboox.ink`, minSdk 26, targetSdk 34. Pen input, erasing, pages, search, bookmarks, the Inkwell memory list, voice capture, reminders and ZIP backup all work without a network. |
| Gateway (optional) | `gateway/` | A Node.js server with no dependencies (Node 22 or newer). It checks a pairing secret, can serve TLS, streams replies over SSE, keeps each task on disk so a reply survives a dropped connection (`src/taskStore.mjs`), and offers tools at three access levels (`isolated`, `workspace`, `mac_full`). |
| Scripts | `scripts/` | `build-and-install.sh` builds the app with JDK 21, the Android SDK (platform 34) and Gradle 8. `benchmark-boox.sh` records launch time and memory on a connected tablet. |

The app never needs the gateway. If the gateway or the internet is out of reach, only AI requests fail; the page and everything on it stay as they are.

## 2. Code map

Kotlin sources live in `android/app/src/main/java/com/neonboox/ink/`.

| Package | Main files | Role |
| --- | --- | --- |
| `epd/` | `SurfaceInkView`, `BooxPenAdapter`, `BooxEpdController` | The writing surface, the ONYX pen SDK and e-paper refresh |
| `ink/` | `StrokeModel`, `TiltStrokeRenderer`, `DigitalInkEngine` | Vector strokes, tilt-aware pencil and fountain pen, ML Kit handwriting recognition |
| `ui/` | `InkApp`, `InkScreens`, `InkViewModel`, `HandwrittenTextRenderer`, `SetupWizardScreen` | Compose screens around the page, handwritten replies, first-run AI setup |
| `riddle/` | `RiddleDiaryScreen`, `RiddleDiarySurfaceView`, `RiddleHandwritingSynthesizer`, `RiddleOracle`, `DiaryVoices`, `RiddleMemoryStore` | The Diary |
| `ai/` | `GatewayClient`, `AiPresets`, `SetupWizard`, `SettingsStore`, `EInkStreamBuffer`, `InkwellMemoryEngine`, `VoiceController`, `ReplySpeech` | Providers, keys and settings, streaming, memory, speech in and out |
| `data/` | `InkDatabase`, `Entities`, `Daos`, `InkRepository`, `BackupManager` | Room database, ZIP backup and restore |
| `docs/` | `DocumentImporter`, `ArtifactSandboxView` | PDF, image and text import; sandboxed HTML artifacts |
| `reminders/` | `ReminderParser`, `ReminderScheduler`, `ReminderReceivers`, `ReminderResilience` | Natural-language reminders on exact alarms |

## 3. Pen and e-ink path

- `SurfaceInkView` draws strokes into an off-screen `Bitmap` on its own `SurfaceView`. It is kept apart from Compose recomposition, ML Kit recognition, network streaming and Room writes, so none of them can hold up the pen.
- On BOOX hardware, `BooxPenAdapter` wraps the [ONYX Pen SDK `TouchHelper`](https://github.com/onyx-intl/OnyxAndroidDemo/blob/master/doc/Onyx-Pen-SDK.md) for raw stylus drawing, pressure and the stylus eraser. Raw drawing is switched off while a menu or sheet is open or the window loses focus, and on-screen controls are cut out of the pen area. Where `TouchHelper` is not available, the view falls back to standard Android pen input with pressure, which is slower.
- `BooxEpdController` is the only class that talks to [ONYX's e-paper API](https://github.com/onyx-intl/OnyxAndroidDemo/blob/master/doc/EPD-Screen-Update.md): `UpdateMode.GU`, `REGAL`, `GC`, and a fast mode for panning and zooming. The ONYX SDK reaches the firmware through reflection that Android blocks for normal apps, so `unlockOnyxFramework()` adds hidden-API exemptions (the `HiddenApiBypass` library) when the app starts. On other devices every call does nothing.
- `TiltStrokeRenderer` uses the pen's tilt: the pencil broadens and softens when tilted, and the fountain pen's width changes with the direction of the stroke.
- `EInkStreamBuffer` gathers streamed AI text into steady chunks so the panel is not repainted for every token. It shows new text at the end of a sentence once 48 characters are waiting, at 160 characters, or after 700 ms. The setting "Show replies word by word" turns the buffering off.

## 4. Handwritten replies and the Diary

- In a notebook, your question and the AI reply are stored as text blocks and drawn in a handwriting font: Dancing Script for cursive, Caveat for neat print. `HandwrittenTextRenderer` drops Markdown symbols from prose but keeps code blocks and tables exact, in a monospaced font.
- The Diary (`riddle/`) answers in ink. `RiddleHandwritingSynthesizer` turns the reply into pen paths: it wraps the words, renders them in Dancing Script, thins each letter to a one-pixel skeleton (Zhang-Suen) and traces the skeleton into ordered strokes. `RiddleDiarySurfaceView` then replays those strokes one by one. `RiddleOracle` streams the reply sentence by sentence through the same `GatewayClient` as the notebook, and `DiaryVoices` holds the "who answers" voices, including one in your own words. Kept Diary pages are stored in Room and included in ZIP backups. The idea comes from [MaximeRivest/riddle](https://github.com/MaximeRivest/riddle).

## 5. AI providers

There are two ways to reach a model:

- **Direct.** The tablet calls the provider itself with a key stored on the tablet. No tools.
- **Gateway.** The tablet sends the page to your gateway, which holds the keys and can run tools.

### Direct, from the tablet

| Provider | API | Streaming | Reads images |
| --- | --- | --- | --- |
| Claude (Anthropic) | `POST /v1/messages` | SSE | Yes |
| GPT (OpenAI) | `POST /v1/chat/completions` | SSE | Yes |
| Gemini (Google) | `POST /v1beta/models/{model}:streamGenerateContent?alt=sse` | SSE | Yes |
| DeepSeek | OpenAI-compatible `chat/completions` | SSE | No |
| Qwen (Alibaba Cloud) | OpenAI-compatible `chat/completions` | SSE | Yes |
| Local server (LM Studio, llama.cpp, Ollama) | OpenAI-compatible `chat/completions` | SSE | If the model can |
| Free presets (provider id `compat`): Groq, Cloudflare Workers AI, OpenRouter free models | OpenAI-compatible `chat/completions` | SSE | Per preset |

Sketch artwork uses OpenAI's `POST /v1/images/generations` (`gpt-image-1`) and needs an OpenAI key, on the tablet or on the gateway.

### Through the gateway

| Provider | API | Streaming | Reads images | Tools |
| --- | --- | --- | --- | --- |
| Anthropic | `POST /v1/messages` | SSE | Yes | Yes |
| OpenAI | `POST /v1/chat/completions`, `/v1/images/generations` | SSE | Yes | Yes |
| DeepSeek | OpenAI-compatible `chat/completions` | SSE | No | Yes |
| Qwen | OpenAI-compatible `chat/completions` | SSE | Yes | Yes |
| Gemini | `POST /v1beta/models/{model}:streamGenerateContent?alt=sse` | SSE | Yes | No |
| Local OpenAI-compatible server (`LOCAL_OPENAI_BASE_URL`) | `chat/completions` | SSE | Yes | Yes |
| Ollama (`OLLAMA_BASE_URL`) | `POST /api/chat` | NDJSON | No | No |

The tools are `web_search` and `run_python` at every level, plus `list_workspace_files` and `analyze_text_file` at `workspace` and `mac_full`. A provider the tablet names is used or refused, never swapped for another one. The gateway has no `compat` provider, so a free preset only works in direct mode.

### Free AI and the setup wizard

On first run, **AI setup** (also under Settings) offers four paths: Free AI, My own API key, Both, or Not now. The free presets live in `ai/AiPresets.kt`. Groq, Cloudflare Workers AI and OpenRouter run through the generic `compat` client; Google's free tier uses the native Gemini client; Ollama uses the local-server client and needs no key. For each free service the wizard shows its limits and whether it may train on what you send. With **Both**, the free service stays the default, and Coding mode, plus photo pages the free model cannot read, go to your paid provider (`heavyProvider`). Cerebras, Mistral and NVIDIA were left out: they need a card, have no free API, or offer trial-only terms.

## 6. Notebook data, memory and backup

- Notes live in a Room (SQLite) database with write-ahead logging. Each schema version is exported to `android/app/schemas/`, so database changes can be checked against what is installed, and notebooks are upgraded in place.
- Strokes are vectors: each point keeps position, pressure, a timestamp and, when the pen reports it, tilt.
- **The Inkwell** keeps short memories on the tablet. When you ask a question on a page that is not private, sentences such as "I prefer…" or "remember that…" are saved. In the Inkwell notebook, or a notebook that allows cross-notebook recall, up to eight memories, ranked by "keep" and shared keywords, go with each question. Every question also carries the last three exchanges from recent pages that are not private. The Memory screen lists every memory, and you can keep or forget each one.
- `BackupManager` writes a ZIP with `ink-data.json` (notebooks, pages, strokes, replies, memories, reminders and Diary pages), `readable-export.md`, and the referenced files under `assets/`. Restore adds records that are missing and keeps existing edits; a page marked private stays private.

## 7. Security and privacy

- **Keys.** On the tablet, API keys and the pairing secret are kept in EncryptedSharedPreferences, and the app sets `allowBackup=false`. Keys never go into ZIP exports, logs or git. On the gateway, keys belong in `gateway/gateway.conf` (gitignored); if the gateway finds keys in its startup environment instead, it switches `run_python` off.
- **Gateway network.** The gateway listens on 127.0.0.1 unless `INK_GATEWAY_HOST` opts in to more. Every route except `/health` needs the pairing secret, and the template's placeholder secret is never accepted. Responses carry no CORS headers, request bodies over 15 MB are refused, and half a TLS configuration is refused rather than falling back to plain HTTP. Configured secrets are stripped from text before it is stored, sent or logged. The tablet accepts only publicly trusted TLS certificates.
- **Access levels.** `isolated` has no file tools. `workspace` reads files under `INK_WORKSPACE_DIR`, with symlinks resolved. `mac_full` reads anything the Mac user can. Credential files (gateway.conf, keystores, `.ssh`, keychains and similar) and gateway data are refused at every level, and an unknown level counts as `isolated`.
- **`run_python`.** Runs only inside the macOS sandbox: no network, no reads of your home folder, `/Users`, `/Volumes` or temp folders, no other programs, writes only in its own temp folder, and it is killed at the timeout. Where that sandbox cannot be shown to work, the tool is not offered.
- **Private pages.** Pages marked Private are left out of AI requests, conversation history and memory recall, and their attachments cannot be sent to AI. Deleting a memory in the Inkwell removes it from the database and from recall at once. Copies in ZIP files you exported earlier, and anything a provider keeps under its own terms, are outside the app's reach.
- **Artifacts.** `ArtifactSandboxView` runs an HTML artifact only after you tap it, in a WebView with no file, content, DOM-storage or database access, with navigation blocked and no bridge to the app.
