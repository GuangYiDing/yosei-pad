# Yosei Pad — Mandatory Engineering Standards & Verification Gate

All human contributors and AI coding agents MUST follow these rules on every change.
These rules are enforced automatically by `scripts/check-invariants.py`, `:app:verifyProjectInvariants`, `.githooks/pre-commit`, and CI (`.github/workflows/verify.yml`).

---

## Mandatory Verification Gate

Before any commit or PR is considered complete, run:

```bash
# Fast pre-commit check (invariants + JVM unit tests + Go vet & race tests)
./scripts/verify.sh --fast

# Full pre-merge gate (adds Android Lint + Debug APK build)
./scripts/verify.sh
```

Enable the repo pre-commit hook once per clone:

```bash
git config core.hooksPath .githooks
```

---

## Hard Engineering Invariants

### 1. Threading, Networking & Protocol Compatibility (`INV-1`, `INV-8`)
- **Zero network I/O on Android Main Thread**: `DatagramSocket.send/receive`, `Socket.connect`, DNS resolution, clipboard image decoding/PNG compression, Tailscale service probes, and `TsnetNative.nativeStop()` MUST execute on `Dispatchers.IO` or a dedicated daemon thread.
- **No silent exception swallowing on network sends**: Never hide `NetworkOnMainThreadException` behind `catch (_: Exception)`. Public `YoseiUdpTransport.send*` methods must enqueue onto the non-blocking outbound queue drained on `Dispatchers.IO`.
- **Generation tokens on async lifecycles**: Every async `start()` / `connect()` coroutine (`YoseiSession`, `YoseiUdpTransport`, `BuiltInTailnetManager`) MUST track its `Job`, check a monotonic `AtomicLong` generation counter before publishing resources or mutating state, and close locally created sockets/bridges if cancelled mid-flight.
- **Bidirectional clipboard wire protocol (`0x05` / `0x08`)**:
  - Match Mac Yosei v0.9.29 1-based `ClipboardType` (`1=text, 2=image, 3=file`).
  - Large/chunked clipboard payloads MUST use `ClipboardTransferEngine` (`0x08 0x00` DATA / `0x08 0x01` ACK, 16 KiB stop-and-wait), with echo suppression to avoid sync loops.
  - Cross-app drag-and-drop MUST invoke `requestDragAndDropPermissions(dragEvent)` before reading external content URIs, and share incoming images safely via `FileProvider`.
  - **Ordered clipboard + paste**: Never send `⌘V` via UDP right after sending clipboard payloads via TCP; always serialize `⌘V` on the ordered TCP control stream (`YoseiSession.sendOrderedPasteCommand()`).
- **Window auto-fill & display sizing**:
  - Mac window auto-fill MUST use Mac Yosei v0.9.29's `{"t":"follow","kind":"fill,caret,context"}` control message (`YoseiWire.buildFillWindowsControl`), never non-existent `t="window"` frames.
  - Display metrics on Android 11+ MUST use `windowManager.currentWindowMetrics.bounds` (`MainActivity.buildDisplayConfig`) so reconnects and orientation changes accurately fill the physical viewport.
- **Built-in Tailscale (`tsnet`) reliability & Yosei service probing**:
  - `YoseiTsnetOpenTcpBridge` MUST synchronously pre-dial `s.Dial` before returning a local bridge port, log dial results via Android logcat, and record failures in `StatusDTO.lastBridgeError`.
  - `BuiltInTailnetManager.pushAndroidInterfacesToGo()` MUST prefer a non-`TRANSPORT_VPN` internet-capable interface for `defaultIf`/`defaultGw` so `tsnet` keeps LAN/Wi-Fi gateway visibility alongside an active Android VPN (`tun0`).
  - `YoseiSession.openTailscaleTcpSocket()` MUST wait briefly when `tsnet` is in `STARTING` (cold start) instead of falling through to an unrelated Android VPN socket.
  - Home screen Tailscale discovery MUST ONLY surface online macOS peers verified by a lightweight Noise XX `msg1 -> msg2` Yosei probe (`TailnetYoseiProbeState.AVAILABLE`). Probes MUST stop right after `msg2` (never send `msg3`, avoiding Mac pairing popups), pause while a session is active, and deduplicate against paired Macs via `hostKeyBase64`.
- **Native Mac Yosei `unlock/1` auto-unlock & hardware key security**:
  - NEVER store plaintext Mac login passwords on Android. Use Mac Yosei v0.9.29's native `unlock/1` (`yosei.unlock.v1`) protocol (`MacUnlockStore` + `YoseiWire` `t="unlock"`): generate per-Mac ECDSA P-256 (`secp256r1`) signing keys in `AndroidKeyStore`, Base64-encode UTF-8 password bytes for `SetUp.password` (Swift `Data`), wrap Mac's rotating `(key, version)` split token with an `AndroidKeyStore` AES-256-GCM key, and persist rotated tokens immediately upon `setUpResult`/`result(ok=true)`.
  - Run all Android Keystore keygen/sign/wrap operations on `Dispatchers.IO`, and bound automatic unlock attempts to at most once per lock cycle to prevent lockout loops.

### 2. Media Codec & Audio Lifecycle (`INV-5`)
- **Join worker threads BEFORE `release()`**: `HevcVideoDecoder`, `OpusAudioPlayer`, and `OpusMicStreamer` MUST stop capture/drain loops and `join()` worker threads BEFORE calling `MediaCodec.stop()/release()`, `AudioTrack.release()`, or `AudioRecord.release()`.
- **No resource leaks on init failure**: Locally created `MediaCodec` / `AudioTrack` / `AudioRecord` instances must be closed in `catch` if `configure()` or `start()` throws before field assignment.
- **HEVC framing & low-latency recovery**:
  - Never misclassify 256–511B HVCC length-prefixed NALUs (`0x00 0x00 0x01 xx`) as Annex-B start codes.
  - Prefer hardware `*.low_latency` HEVC decoders with decoupled input/output loops; bound tail NACK pacing and keyframe requests in `YoseiUdpTransport` to prevent keyframe/NACK storms.
  - `HevcVideoDecoder` must clear `awaitingKeyframe` ONLY after a keyframe is successfully queued; dropped frames must re-arm `awaitingKeyframe = true` and request a fresh keyframe.
- **Mute authority**: `OpusAudioPlayer.onAudioPacket()` must never auto-start playback when `muted == true`; switching `AudioDestination.MAC` must set `audioPlayer.muted = true`.
- **No busy loops on audio errors**: Negative return values from `AudioRecord.read()` must terminate capture cleanly instead of spinning.

### 3. Input, IME & UI Correctness (`INV-2`, `INV-7`)
- **USB HID keyboard wire mapping**: `MacKeyMap.kt` and all shortcut/custom-key UIs MUST emit USB HID Usage IDs (Usage Page `0x07`, e.g., Backspace `0x2A`, `;` `0x33`) and Mac Yosei's 5-bit wire modifier mask (`Shift=0x01, Ctrl=0x02, Option=0x04, Command=0x08, CapsLock=0x10`)—NEVER Carbon `kVK_*` codes.
- **Trackpad vs Direct Touch**: `directTouchWhenMouseConnected` MUST be gated on real hardware mouse/touchpad presence (`isMouseConnected()`).
- **CJK-safe context-preserving IME bridge**: Invisible soft-keyboard bridges MUST use `TextFieldValue`, keep composing text untouched while `composition != null`, and preserve committed context (`PadUiLogic.processImeBridgeDiff`) rather than resetting to a `" "` sentinel so CJK associative prediction (`联想`) and virtual `KEYCODE_DEL` Backspace sync work cleanly.
- **Do not hijack in-app text input**: `MainActivity.dispatchKeyEvent` MUST bypass remote key forwarding whenever Settings, Sandbox, or any in-app text field has focus.
- **No per-frame shader allocation**: Never instantiate `RuntimeShader(...)` inside a Compose `Canvas { ... }` draw scope; cache shaders and paints with `remember`.
- **Safe responsive tablet layout math**: Use `PadUiLogic.computeLogicalDisplaySize`, `PadUiLogic.computeHomeCardLayout`, `PadUiLogic.clampPopoverOffset`, and `PadUiLogic.computeZoomedCursorPx`. Never apply `.verticalScroll()` to individual Home cards inside a row; use `LazyVerticalGrid` for 3+ devices so cards never clip or occlude on landscape tablets.

### 4. Preference Persistence Completeness (`INV-6`)
- Every persistent field added to `PadPreferences` (`YoseiTheme.kt`) MUST be added to both `PadUiLogic.serializePreferences()` and `PadUiLogic.deserializePreferences()`, and covered by `InputAndUiLogicTest.preferences_roundTrip_persists_every_non_ephemeral_field`.
- Session-ephemeral fields (not persisted across restarts) must be explicitly allowlisted in `scripts/check-invariants.py`.

### 5. Security, Privacy, Release Hygiene & Native Go/JNI (`INV-3`, `INV-4`)
- **`android:allowBackup="false"` is mandatory** in `AndroidManifest.xml` so E2EE Curve25519 private keys and WireGuard state are never exported to cloud backup.
- **Never commit secrets or personal data**: Keep release keystores (`*.jks` / `*.keystore`) and passwords outside the repo (`YOSEI_RELEASE_*` env vars only), and sanitize all documentation screenshots (no real user names, emails, personal avatars, private IPs, or chat contents).
- **Zero unfreed `C.CString` allocations**: Never allocate `C.CString` inside `tsnet-android/*.go` without an explicit `C.free` (except `YoseiTsnetGetStatusJson`, whose return pointer is freed by `YoseiTsnetFreeString` in `jni_bridge.c`).
- **Keep `jni_bridge.c` host-testable**: Guard Android `<jni.h>` / `<android/log.h>` glue with `#ifdef __ANDROID__` (with host `#else` stubs) so `go vet ./...` and `go test -race ./...` always run on macOS/Linux hosts.
- **16 KB ELF page alignment (Android 15/16/17)**: `scripts/build-tsnet.sh` MUST link `libyosei_tsnet.so` with `-extldflags=-Wl,-z,max-page-size=16384` and `app/build.gradle.kts` MUST keep `packaging { jniLibs { useLegacyPackaging = false } }`.
- **Any edit to `tsnet-android/` MUST rebuild `jniLibs`** (`./scripts/build-tsnet.sh`) and pass `go vet` + `go test -race`.
