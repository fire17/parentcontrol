# parentcontrol — Android (P1a)

One Gradle project, three modules (DESIGN D1). Source of truth: the design notes (kept outside this repository).

| module | kind | what |
|---|---|---|
| `core` | pure Kotlin/JVM library (`kotlin("jvm")`) | policy model + engine, policy store state machine, `pcontrol/1` framing + typed messages, kid-side auth/session handler, pairing code + payload, PIN hashing. No Android, no iroh. |
| `kid` | Android app `com.fire17.parentcontrol.kid` | P1a stub: one Compose screen, calls `core`. |
| `parent` | Android app `com.fire17.parentcontrol.parent` | P1a stub: one Compose screen, calls `core`. |

**No module or directory is named `app`, and every build dir is `out/<module>`** (DESIGN D2: the
a local tool on the build machine sends on any `app/build/outputs/apk/release/*.apk` it finds). Debug builds only.

## Build

```sh
cd <this repository>
export JAVA_HOME=<a JDK 21>
./gradlew --no-daemon :core:test                              # JVM unit tests
./gradlew --no-daemon :kid:assembleDebug :parent:assembleDebug
# APKs: out/kid/outputs/apk/debug/kid-debug.apk, out/parent/outputs/apk/debug/parent-debug.apk
```

Toolchain mirrors a sibling app of the same author: Gradle 8.11.1 wrapper, AGP 8.9.2, Kotlin 2.3.10
(+ the Kotlin Compose compiler plugin), compileSdk/targetSdk 35, minSdk 29, Compose BOM 2025.06.00,
`computer.iroh:iroh-android:1.1.0` with a sibling app's packaging excludes, arm64-v8a only.
`local.properties` (not in the repository) or `ANDROID_HOME` points at the Android SDK.

`core` uses `org.json` as `compileOnly` (+ `testImplementation org.json:json:20231013`): on Android
the apps use the platform's built-in `org.json`; JVM tests use the Maven artifact.

## core API for app lanes (package `com.fire17.parentcontrol.core`)

Frozen for P1b. Everything public carries KDoc; read the source for exact semantics.

**Model** (`Policy.kt`)
- `Mode` (`FULL`, `PARTIAL`, `LIMITED`; `Mode.fromWire`)
- `Contact(name, number)`, `Policy(rev, mode, allowlist, contacts, setBy, ts)` — valid by construction;
  `toJson()`, `Policy.fromJson/parse` (strict), `Policy.UNPAIRED` (FULL, rev 0), `Policy.FIELDS`
- `Limits` (all caps), `WireFormatException`, `Packages.isValid`, `NodeIds.isValid`

**Decisions** (`PolicyEngine.kt`)
- `AlwaysAllowed.of(ownPackage, defaultDialer, extra)`, `AlwaysAllowed.SYSTEM_PACKAGES`
- `PolicyEngine(countryCode = "972")`: `isAllowed(policy, always, pkg)`,
  `launcherApps(policy, always, installed) { pkg }` / `launcherPackages(...)`,
  `mayCall(policy, number, extraEmergency)`, `isEmergency(number, extraEmergency)`, `EMERGENCY_NUMBERS`
- `PhoneNumbers.normalize(raw, countryCode)`

**Policy state** (`PolicyStore.kt`) — kid only
- implement `PolicyStorage` (`read/write(Slot.PRIMARY | Slot.LAST_GOOD)`)
- `PolicyStore(storage)`: `load()`, `current()`, `source(): LoadSource`, `propose(policy, setBy, now): ApplyResult`
  (`APPLIED` / `STALE` / `WRITE_FAILED`). Failure rule: corrupt → last good; none → FULL;
  corrupt with no good copy → FULL + `LoadSource.CORRUPT_NO_GOOD` (show it).

**Wire** (`Frames.kt`, `Protocol.kt`, `KidAddr.kt`)
- `Frames.ALPN = "pcontrol/1"`, `Frames.MAX_FRAME_BYTES`, `readJson(ByteReader)`, `writeJson(ByteWriter, json)`,
  `encodeJson`, `decodeJson`, `Frames.reader(InputStream)` / `writer(OutputStream)`; `ProtocolException.reason`
  (`TRUNCATED`/`OVERSIZED`/`EMPTY`/`MALFORMED`) → close the connection.
  iroh adapters: `ByteReader { n -> recv.readExact(n.toUInt()) }` (map iroh's end-of-stream to `java.io.EOFException`),
  `ByteWriter { b -> send.writeAll(b) }`.
- `Cmd`, `Request` (`Pair`, `State`, `Apps`, `Icon`, `SetPolicy`, `SetPin`, `AddParent`; `toJson`, `Request.fromJson`)
- `Reply` (`Paired`, `State(policy, tier, health, appVersion, addr?)`, `Apps`, `Icon`, `PolicyResult`, `Ok`,
  `NewCode`, `Error(ErrorCode)`; `toJson`, `Reply.fromJson(cmd, json)`), `ErrorCode`, `AppInfo`,
  `Health(defaultHome, usageAccess, overlay, notifications, batteryExempt, callRedirection)`, `Icons.MAX_PX`
- `KidAddr(relayUrl?, directAddresses)` — optional ways to reach the kid; `RelayUrls`, `DirectAddrs`
- `Privacy.REPLY_FIELD_PATHS` — the privacy contract; every `Reply.toJson()` enforces it at runtime.

**Kid handler** (`KidSession.kt`) — kid only
- implement `ParentStore`, `PairingCodeStore`, `AppCatalogue`, `KidDevice` (incl. optional `addr()`), `Clock`
- `KidSession(...)`: `handleFrame(remoteNodeId, json): Outcome(reply, close)`, `handle(remoteNodeId, request)`,
  `issueCode()`, `activeCode()`; `MAX_WRONG_TRIES = 5`

**Pairing / PIN** (`Pairing.kt`)
- `PairingCode.generate/normalize/isWellFormed/matches`, `ALPHABET`, `LENGTH`
- `PairingPayload(nodeId, code, addr = KidAddr.NONE)`: `format()` / `parse()` / `parseOrNull()` —
  `pcontrol:1:<nodeId>:<code>[?relay=<enc>][&direct=<enc>,<enc>]` (versioned; other versions rejected)
- `PinHash.hash(pin)` (parent side) / `verify(pin, encoded)` (kid side) / `isWellFormed`, `isValidPin`

Parent-side flow sketch: `PairingPayload.parse(qrText)` → dial `nodeId` on ALPN `pcontrol/1` →
`Frames.writeJson(w, Request.Pair(code, name).toJson())` → `Reply.fromJson(Cmd.PAIR, Frames.readJson(r))`.
