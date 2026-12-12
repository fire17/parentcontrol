# parent — the parent app (P1b)

`com.fire17.parentcontrol.parent`. A parent uses it to connect to a child's phone and choose what that
phone may do. Source of truth: the design notes (kept outside this repository). Talks to the kid app only through `core`'s
`pcontrol/1` protocol over iroh.

**Status: written, NOT BUILT, NOT RUN.** It was written during a disk hold (no Gradle allowed). Nothing
here has been compiled, unit-tested, installed or tried on a device or emulator.

## Screens (Hebrew first, RTL; English in `values-en`)

| Screen | What the parent sees / does |
|---|---|
| Lock | The phone's own fingerprint/face or PIN prompt, before any child data is drawn (on open and when coming back), and again before a change if the unlock is older than 30 s. With no screen lock: a plain warning, then the parent may continue. |
| Saved data unreadable | The encrypted file exists but cannot be read. Nothing is saved meanwhile. "Try again" reads it again; "start over" (confirmed) moves it to `vault.bin.bad` and starts empty. A failed SAVE is different: state stays in memory, saving is retried, a line says so. |
| Welcome | The name the child sees ("אמא", "אבא"). |
| Children | List of connected children: mode, "waiting", warnings. Button to connect a child. |
| Connect | Paste or type the kid's connection text (`pcontrol:1:…`). **QR scan: NOT DONE** (disabled button with a plain reason, `ui/QrScanner.kt` stub). |
| Child | Three big mode buttons (מלא / חלקי / מוגבל), one line each, with warnings on the button itself (e.g. "calls are not limited", "apps are only hidden"). Who set the current mode and when. The waiting change ("ממתין, יוחל כשהטלפון יהיה זמין"). Notices: another parent changed it first (with "try my change again"), the kid's settings were reset (one-tap restore, or both rule sets side by side if another parent already set new ones), the kid no longer knows this phone. Health in plain words and the protection level. Rename (local only), remove (local only). |
| Apps (PARTIAL) | The kid's launchable apps with icons (in memory only), search, select all / clear all. Saving switches to PARTIAL. |
| Parents' numbers (LIMITED) | Name + number, checked and normalized with `core`. Saving switches to LIMITED. |
| Override code | 4–8 digits, typed twice. Hashed on this phone (`core` PinHash); only the hash is sent. |
| Add a parent | Gets a single-use code from the kid and shows the connection text to copy (marked private). QR display: NOT DONE. |

A change is shown as applied only when the kid's own reply contains it. Until then it is "waiting". It is
retried with backoff while the app runs and right away when the network comes back. It is saved, so it is
also retried the next time the app opens.

## Permissions (`permissions-baseline.txt`, checked by `parentPermissionsCheck` before every assemble)

| Permission | Why |
|---|---|
| INTERNET | iroh: reach the child's phone (relay + direct paths). |
| ACCESS_NETWORK_STATE | Retry a waiting change as soon as the network comes back. |
| POST_NOTIFICATIONS | Reserved for "applied / could not apply" notifications; not requested yet. |
| USE_BIOMETRIC | App lock (fingerprint/face or the phone's PIN). |

The check fails the build if the merged manifest differs from the baseline, or contains location /
contacts / SMS / call log / audio / storage / all-packages permissions.

## Privacy

Only what `core`'s privacy allowlist lets the kid send is shown or stored. There is no "what is the child
doing now", no usage, no location, no message content, and no "last seen". The kid's endpoint id is a
secret: it never appears in a log, an exception or a `toString()`, and it is shown only in the add-parent
text, on request. Storage is `filesDir/vault.bin`, AES-256-GCM with an Android Keystore key, written
atomically. Backup and device transfer are off. `FLAG_SECURE` on the whole app blocks screenshots and the recent-apps thumbnail (so the add-parent text never shows there). iroh's own log is OFF (its warnings contain IP addresses).

## Code map

- `logic/`: pure Kotlin, JVM-tested. `ParentController` (pair, refresh, the pending-change queue, apps,
  icons, PIN, add parent), `Reconcile` (rev handling, conflicts, lost replies, reset detection),
  `Backoff`, `HealthMapper` + `ModeWarnings`, `Editors`, `LockPolicy`, `VaultCodec`, `Model`.
- `net/`: `Transport` (the one interface), `FramedLink` (core framing), `IrohTransport` (presetN0,
  ALPN `pcontrol/1`, connect timeout, `remoteId()` check, one connection per action).
- `android/`: `KeystoreVaultStore`, `AppLock`, `ParentApp` (retry loop, network callback).
- `ui/`: Compose screens, `Words` (enum → string resource), `QrScanner` stub.
- `src/test/`: `LogicTest`, `ControllerTest` (against core's real `KidSession` over byte frames),
  `FramedLinkTest`.

## Build (only after the disk hold is lifted)

```sh
cd <this repository>
export JAVA_HOME=<a JDK 21>
./gradlew --no-daemon :parent:testDebugUnitTest :parent:assembleDebug
# APK: out/parent/outputs/apk/debug/parent-debug.apk
```

## NOT verified / known limits

- **Nothing was compiled or run** (disk hold): not the unit tests, not assemble, not the permission check.
  There is no APK yet.
- **Not tried on any phone or emulator:** the screens, the right-to-left layout, the lock prompt, the
  Keystore, the clipboard, the network callback.
- **Reaching the child's phone across two real networks** (two homes, or mobile data) was never tested.
  Dial-by-id was proven only inside one program on one Mac (`notes/verify/probe-lookup.md`).
- **No retry after Android kills the app.** WorkManager was not added because downloads were banned. A
  waiting change is saved and retried the next time the app is opened.
- **QR scanning is a stub.** Pairing works by pasting or typing the text. Showing the add-parent text as
  a QR code is also not done.
- **This phone's secret key lives in the encrypted saved data.** Clearing the app's data, uninstalling,
  or a factory reset means pairing every child again. If the saved data cannot be read, the app saves
  nothing until the parent chooses "try again" or "start over". Start over moves the old file to
  `vault.bin.bad`; it is not deleted.
- **A phone with no screen lock:** the app says plainly that anyone holding the phone can change the
  child's rules, and lets the parent continue.
- **Places that may not compile** (could not build to check):
  1. `IrohTransport`: comparing ids with `remote == expected` (with a text comparison as a fallback),
     `recv.readExact(n.toUInt())` / `send.writeAll(..)` inside suspend functions, and
     `Endpoint.bind(EndpointOptions(preset = .., secretKey = ..))` relying on default values.
  2. `AppLock`: `setAllowedAuthenticators` (Android 11+) and the older `setDeviceCredentialAllowed`
     (Android 10).
  3. `ParentUi`: a few Compose details (`minLines`, `BackHandler`, a list inside a weighted column).
  4. `build.gradle.kts`: the permission-check task class written inside the build script.

> 2026-12-02 (lead): CAMERA removed from the manifest and the baseline. QR scanning is not built, and an unused camera permission on a parental-control app is the wrong thing to ship. Add it back in the same change that adds a real scanner.
