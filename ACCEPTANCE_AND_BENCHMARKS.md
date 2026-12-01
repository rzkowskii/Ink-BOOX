# Acceptance checklist and benchmarks

What is tested automatically, what has been checked on a real BOOX Tab Ultra C Pro, and what still needs a person with the pen in hand.

## 1. Automated tests

```bash
./scripts/build-and-install.sh debug          # builds the debug APK and runs the JVM unit tests; installs nothing
cd gateway && node --test test/*.test.mjs     # gateway tests (Node 22 or newer)
```

| Area | Where |
| --- | --- |
| Gateway pairing secret: exact match only, placeholder and short secrets refused, every route except `/health` locked | `gateway/test/security.test.mjs` |
| Gateway hardening: no CORS headers, malformed requests get 400, bodies over 15 MB get 413, task ids cannot leave the task folder | `gateway/test/security.test.mjs` |
| Gateway access levels: unknown values fall back to `isolated`, `workspace` stays inside its folder through `..` and symlinks, credential files refused at every level | `gateway/test/security.test.mjs` |
| Gateway listening and TLS: loopback unless configured, half a TLS setup refused, self-signed certificates flagged, secrets stripped from text | `gateway/test/security.test.mjs` |
| Gateway tasks: bearer check, completed tasks reconciled, a reply kept after the tablet disconnects | `gateway/test/gateway.test.mjs` |
| `run_python` sandbox: no network, no reads of your files, no writes outside its folder, no child processes, killed at the timeout. Skipped where the macOS sandbox is not available. | `gateway/test/sandbox.test.mjs` |
| Reminders: weekly reminders across a Sydney daylight-saving change, next alarm kept in its saved time zone | `InkUnitTests` |
| Replies: code blocks and tables kept exact, Markdown symbols dropped from handwritten prose | `InkUnitTests` |
| Strokes: vector JSON round trip, undo and redo, one undo step per erase gesture | `InkUnitTests`, `PenCoreUnitTests` |
| Pen tilt: Wacom tilt range, pencil shading, fountain-pen nib width | `WacomEmrUnitTests` |
| Colour screen: replay pace matched to the panel, pure-white paper mode | `Kaleido3DisplayUnitTests` |
| AI setup: presets, free and paid paths, routing for **Both**, keys kept when switching | `AiSetupUnitTests` |
| Conversation history: valid turn order, unanswered questions dropped | `AiHistoryUnitTests` |
| Diary: sentence streaming, handwriting skeleton tracing, kept pages and recall | `RiddleDiaryUnitTests` |

The unit tests live in `android/app/src/test/java/com/neonboox/ink/`.

## 2. Launch and memory baseline

`scripts/benchmark-boox.sh [package]` prints the tablet's model and firmware, cold-starts the app five times and reports its memory. Run it with the tablet connected over USB.

One run so far, on 29 November 2026, on a BOOX Tab Ultra C Pro with a pre-release build of Ink:

- Device: `TabUltraCPro`, Android 13 (SDK 33), firmware build `TKQ1.230721.002`, 1860 × 2480 display at 300 dpi, battery at 100%.
- Cold start (`TotalTime` over five force-stop-and-launch runs): 409, 376, 398, 400 and 388 ms, median 398 ms.
- Total PSS after the last launch: 126,603 KiB.

These numbers come from one tablet and one build. Treat them as a baseline to compare against, not a promise.

Pen-to-display latency cannot be measured from adb. To compare it with BOOX Notes, film both apps with a high-speed camera, in the same refresh mode (`GU` or `REGAL`) and at the same battery level.

## 3. Checks on a real tablet

Done with pre-release builds on a BOOX Tab Ultra C Pro. "Injected touch" means input sent over adb: it does not use the hardware pen path, so pen behaviour still needs the physical stylus.

- [x] Read the tablet's hardware and firmware (see the baseline above).
- [x] Page switching keeps strokes, and undo survives leaving the page (injected touch, debug build).
- [x] With a local test stream: save two strokes, switch pages mid-reply and come back. Exactly one prompt was sent and one reply saved.
- [x] Sketchbook lasso after pan and zoom (injected touch): a drag moved only the enclosed stroke, kept its pressure and timestamps, and survived undo, redo and a relaunch.
- [x] Import a text file and an image from the BOOX file picker. A local gateway fixture confirmed that only the selected attachment went into each request, and private pages hid the attachment action.
- [x] Read aloud and Stop reading on a local reply. Android reported an active speech audio track during playback.
- [x] Launch with missed daily and weekly reminders: the next alarms were scheduled in their saved time zone.
- [x] Notification permission prompt; a future reminder imported from a ZIP posted a notification while the app was in the background.
- [x] Export and re-import a filled ZIP through the BOOX file picker: private page flag, vector stroke, image bytes, memory and a snoozed reminder all came through. A ZIP with a malformed stroke failed without importing anything.

Still to do:

- [ ] Compare stylus latency, pressure, the hardware eraser, palm rejection and ghosting with BOOX Notes, side by side.
- [ ] Write a prompt by hand, check and correct the recognised text, receive a streamed reply, switch Cursive and Print, then force-close and reopen.
- [ ] Keep writing with the stylus while a reply streams in, and watch for dropped strokes, slower ink or refresh marks.
- [ ] Inkwell: memory recall, the source of a memory, keep, and forget.
- [ ] Lasso with the physical stylus; PDF page questions, cited research and Python with a configured provider.
- [ ] A spoken prompt through Stop, Keep and Discard, and Ask aloud with a configured provider.
- [ ] Reminders across screen sleep, a reboot and a time-zone change.
- [ ] Restore an exported ZIP into a clean install.
