# FamilyGuard — Phase 1: Research & Architecture

> Status: **DRAFT — awaiting founder approval.** No code has been written yet.
> Date: 2026-11-28 · Scope: Android child devices first; parent app on Android + iOS.

## Revision 2 (2026-11-28): decisions for a non-technical owner

The owner is not a developer, so Claude makes all technical decisions. Revision 2 changes the following to minimise external accounts, installs and manual steps. **Where it conflicts with the rest of this document, Revision 2 wins.**

| Topic | Rev 1 | **Rev 2 decision** | Why |
|---|---|---|---|
| Parent app | React Native / Expo mobile app | **Web dashboard (React + Vite, PWA)** served by the backend. It opens in any browser (Android, iPhone, PC) and can be "added to home screen". A store app comes later, reusing the same API. | No app-store accounts, no builds, nothing to install for the parent. Works on iPhone on day 1. |
| Parent authentication | Firebase Auth | **Built-in email + password** (argon2id hashing, short-lived JWT + rotating refresh tokens) | Zero external accounts for testing. Can migrate to or add Google/Apple sign-in later. |
| Push to child device | FCM | **Polling (30–60 s) + WebSocket while the service runs.** FCM is added later as an optional "wake-up". | Needs no Firebase project to start. FCM requires creating one, which I will guide when needed. |
| Running the backend | Docker Compose | **One double-click `start.bat`**: Node.js API + a local PostgreSQL started automatically | The owner's PC (i3, 12 GB RAM, 18 GB free) is too weak for Docker Desktop. |
| Building the APK | Android Studio | **Android command-line SDK + Gradle wrapper**, run by Claude on this PC. The output is a ready `FamilyGuard-Child.apk`. | No IDE for the owner to learn. Saves ~5 GB of disk. |
| Testing the child app | Emulator + devices | **Automated JVM unit tests here; the owner tests on a real phone** following a click-by-click guide | An emulator is not usable on this hardware. |
| Phone ↔ backend during testing | Cloud | **Same home Wi-Fi as the PC** (phase 2). **Cloud hosting** (Phase 5, or earlier if needed for remote testing). | Cloud hosting needs an account and payment, so it is deferred until we need remote testing. |

Everything else (Kotlin child app, Standard + Protected modes, NestJS, PostgreSQL, rule engine, database and API design) is unchanged.

---

Legend used throughout: ✅ **Fully achievable** · 🟡 **Partially achievable / bypassable** · ❌ **Not achievable on Android** · 🔒 **Needs Device Owner**

---

## 0. Executive summary

1. **One fact decides the product: whether FamilyGuard is the Device Owner of the child's phone.**
   - In **Standard Mode** (a normal app from Google Play on an existing phone), FamilyGuard can *measure* almost everything, but it can only *enforce* rules by covering apps with a block screen and running a local VPN. A child who knows how can revoke permissions, turn off the VPN, boot into safe mode or factory-reset the phone. We **cannot prevent** that. We **can detect** most of it and alert the parent.
   - In **Protected Mode** (FamilyGuard is the Device Owner, set up via a QR code on a freshly reset phone), Android itself enforces the rules. Apps are suspended by the OS. The VPN is locked on. Installs, uninstalls, safe mode, new users and factory reset from Settings can all be blocked. This is the "real" product.
   - **Recommendation:** ship both modes on the same codebase. Market Protected Mode as the recommended setup, and offer Standard Mode as an "install on an existing phone" option, labelled honestly.
2. **Internet control is done on the device with Android's `VpnService`, not on the router.** The VPN never sends traffic to our servers. It works on mobile data and on any Wi-Fi, in any country. Router control is a separate future add-on that only applies to the home network.
3. **Architecture:** a native Kotlin child app with a local policy engine that keeps working offline. A NestJS modular monolith, PostgreSQL and Redis on the backend. FCM is used only to wake the device, never as the source of truth. The parent app is cross-platform, with **React Native (Expo) + TypeScript recommended** (see §2.4).
4. **Accessibility services are not part of the enforcement design.** They are fragile, Play restricts them, and Android 13+ blocks them for sideloaded apps.

---

## 1. Technical feasibility analysis

### 1.1 Feasibility matrix

| # | Feature | Standard Mode (Play app, no reset) | Protected Mode 🔒 (Device Owner) | Router-level | How it works / notes |
|---|---|---|---|---|---|
| **A. Device management** |
| A1 | Multiple children / devices per family | ✅ | ✅ | — | Server-side data model. |
| A2 | Online/offline status, last sync | ✅ (approximate) | ✅ (approximate) | — | Heartbeat every ~5 min from a foreground service. Doze mode and poor networks make "offline" a heuristic, so we show "last seen X min ago". |
| A3 | Offline/reconnect notifications | ✅ | ✅ | — | Server detects a missed heartbeat (Redis TTL) and notifies after a debounce of about 15 min. |
| A4 | Remote "pause device" | 🟡 full-screen block overlay; child can get around it by revoking the overlay permission (we detect this) | ✅ suspend all non-essential packages (`setPackagesSuspended`) and/or `lockNow()` | — | Phone, emergency dialer and parent-approved apps always stay available. |
| A5 | Remote "pause internet" | 🟡 local VPN blackhole; child can disconnect the VPN (we detect this via `onRevoke`) | ✅ always-on VPN in lockdown + `DISALLOW_CONFIG_VPN` | 🟡 home Wi-Fi only | See §1.3. |
| A6 | Enable/disable restrictions remotely | ✅ | ✅ | — | Policy version push. |
| **B. Internet control** |
| B1 | Fully block internet for a child | 🟡 | ✅ | 🟡 | Same mechanism as A5, applied to all of the child's devices. |
| B2 | Internet only during scheduled hours | 🟡 | ✅ | 🟡 | Schedules are evaluated **on the device in the child's time zone**, so they work offline. |
| B3 | Daily data quota (e.g. 1 GB/day) — *measure* | ✅ | ✅ | 🟡 | `NetworkStatsManager` (needs Usage Access). Mobile + Wi-Fi, per app. Small lag (seconds to minutes). |
| B4 | Daily quota — *enforce when exhausted* | 🟡 | ✅ | 🟡 | Enforced like B1. Overrun of a few MB is possible because stats lag. With several devices offline at once, each device enforces a local share. |
| B5 | Auto reset daily / parent boost | ✅ | ✅ | — | Resets at the child's local midnight. A boost is a server-side `quota_adjustment` that is pushed to devices. |
| B6 | Daily & weekly consumption reports | ✅ | ✅ | — | |
| **C. App management** |
| C1 | List installed (launchable) apps | ✅ | ✅ | — | `<queries>` for launcher intents. **No `QUERY_ALL_PACKAGES`** (Play-restricted). |
| C2 | Block an app | 🟡 detect foreground app via `UsageStatsManager` and show a block screen within ~0.5–1 s | ✅ `setPackagesSuspended` (the OS refuses to launch it) | ❌ | Router can only block domains, not apps. |
| C3 | Always-allow app (e.g. WhatsApp) | ✅ | ✅ | — | Highest priority in the rule engine (§4.4). |
| C4 | Daily time limit per app | 🟡 | ✅ | ❌ | Usage is counted from usage events. At the limit, the app is blocked or suspended. |
| C5 | App schedules | 🟡 | ✅ | ❌ | |
| C6 | App groups / categories ("Social", "Education") | 🟡 | 🟡 | — | Custom groups ✅. Automatic categories are partial: `ApplicationInfo.category` (set by developers, often missing) plus our own curated package catalog. There is no public Play Store category API. |
| **D. Smart modes** |
| D1 | Study / Sleep / Free-time / Custom modes | ✅ as rule bundles | ✅ | — | A mode is a reusable set of app, group, internet and web rules plus a schedule. Enforcement strength follows the device's mode (Standard vs Protected). |
| D2 | Emergency calls during Sleep Mode | ✅ | ✅ | — | Android always allows emergency calls. The dialer and the parent's contacts app stay on the allowlist. |
| **E. Download / install restrictions** |
| E1 | Prevent installing new apps | ❌ prevent · 🟡 **detect and auto-block until the parent approves** | ✅ `DISALLOW_INSTALL_APPS`, `DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY` | — | Standard: poll `PackageManager.getChangedPackages()`. A new app is blocked by default and the parent gets an "approve?" request. |
| E2 | Restrict app store access | 🟡 block the Play Store like any app | ✅ suspend it or block installs | — | Blocking installs (rather than the store) keeps system updates working. |
| E3 | Block "download" buttons inside third-party apps | ❌ | ❌ | ❌ | **Not possible on Android.** We can block the whole app, block domains, or block installs. We cannot control buttons inside another app. |
| E4 | Prevent changes to FamilyGuard settings | 🟡 parent PIN inside our app; device admin makes uninstall a two-step process; tampering is detected | ✅ `setUninstallBlocked`, `DISALLOW_SAFE_BOOT`, `DISALLOW_ADD_USER`, `DISALLOW_DEBUGGING_FEATURES`, `DISALLOW_CONFIG_DATE_TIME`, `setUserControlDisabledPackages` | — | |
| **F. Website filtering** |
| F1 | Domain block/allow lists | 🟡 DNS filtering inside the local VPN | ✅ (VPN locked on) | 🟡 home only | Filtering is by **domain only**. Full URLs/paths are hidden by HTTPS. |
| F2 | Age-appropriate categories | 🟡 | 🟡 | 🟡 | Needs a category database: an upstream family resolver (e.g. Cloudflare for Families / CleanBrowsing) in the MVP; licensed category feeds later. |
| F3 | Safe search (Google, YouTube, Bing) | ✅ when DNS is ours | ✅ | ✅ | DNS rewrite to `forcesafesearch.google.com`, `restrict.youtube.com` / `restrictmoderate.youtube.com`, `strict.bing.com`. |
| F4 | Known bypasses | DoH inside apps, VPN apps, hard-coded IPs, Private DNS | Mostly closed (`DISALLOW_CONFIG_VPN`, `DISALLOW_CONFIG_PRIVATE_DNS`, well-known DoH resolver IPs dropped) | — | Public DoH/DNS resolver IPs are routed into the tunnel and dropped, which forces apps back to system DNS. |
| **G. Reports** |
| G1 | Screen time total & per app | ✅ | ✅ | — | `UsageStatsManager.queryEvents` (foreground/background events), aggregated on the device. |
| G2 | Internet per day / per app | ✅ | ✅ | 🟡 | |
| G3 | Most-used apps, weekly charts, history | ✅ | ✅ | — | Daily aggregates on the server. |
| G4 | Blocked-attempt counts | ✅ for *our* blocks (app launches, DNS blocks) | ✅ | — | We cannot count attempts that never reach us. |
| **Other** |
| X1 | Factory reset protection | ❌ (device just goes silent → parent alerted) | 🟡 `DISALLOW_FACTORY_RESET` blocks Settings reset. A recovery-mode wipe is still possible, but then Factory Reset Protection requires the *parent's* Google account if configured (`setFactoryResetProtectionPolicy`, API 30+) | — | |
| X2 | Hidden / stealth monitoring | ❌ **by design** | ❌ **by design** | — | Persistent notification, visible icon, and a child-facing "what's restricted and why" screen. Also required by Play's stalkerware policy. |
| X3 | iPhone as *child* device | — | — | — | Out of scope. A future build would use Apple's Screen Time APIs (FamilyControls / ManagedSettings), which is a different product architecture. |

### 1.2 What happens when the child tries to get around it

| Action by child | Standard Mode | Protected Mode 🔒 | What the parent sees |
|---|---|---|---|
| Force-stops / disables FamilyGuard | Possible. The foreground service restarts on next boot or unlock; it cannot restart while force-stopped. | Blocked (`setUserControlDisabledPackages`, `DISALLOW_APPS_CONTROL`) | "Protection interrupted" when heartbeats stop |
| Revokes Usage Access / Overlay | Possible. App blocking degrades. | Blocking still works (suspension doesn't need these). Usage reports degrade until re-granted. | "Permission removed: Usage Access" (reported on next sync), plus a prompt on the child device |
| Turns off VPN / installs another VPN | Possible. We get `onRevoke()`, report it, and block the other VPN app as an app. | Blocked (always-on + lockdown + `DISALLOW_CONFIG_VPN`) | "Internet filtering turned off" |
| Uninstalls FamilyGuard | Must first deactivate device admin (if enabled), then uninstall. Cannot be prevented. | Blocked (`setUninstallBlocked`) | Device goes permanently offline → alert after the debounce period |
| Safe mode boot | Third-party apps don't run → no enforcement | Blocked (`DISALLOW_SAFE_BOOT`) | Gap in heartbeats |
| Factory reset | Possible; all our data is wiped | Blocked in Settings; recovery-mode reset leads to FRP lock (§X1) | Device offline. After a reset, the device must be enrolled again. |
| Changes date/time to escape schedules | Detected (`ACTION_TIME_CHANGED` + server time from each sync + `elapsedRealtime` checks) | Blocked (`DISALLOW_CONFIG_DATE_TIME`) | "Clock changed" event |
| Airplane mode / no network | Rules **keep working** (local engine). Only remote commands are delayed. | Same | "Last seen 3 h ago" |
| Second user / Private Space (Android 15) / work profile | Apps there are **invisible to us** — a real gap | Blocked (`DISALLOW_ADD_USER`, `DISALLOW_ADD_MANAGED_PROFILE`, Private Space restriction on API 35+ — to be verified on devices) | Standard: we can only detect that extra profiles exist |
| ADB / developer options | Possible | Blocked (`DISALLOW_DEBUGGING_FEATURES`) | — |

**Principle:** in Standard Mode we promise *"FamilyGuard tells you when protection is turned off"*, not *"FamilyGuard cannot be turned off."* The UI and marketing must say this clearly.

### 1.3 Blocking the internet vs. restricting apps vs. router control

| | **App restriction** | **On-device internet block (VPN)** | **Router-level control** |
|---|---|---|---|
| What it controls | Whether an app can **open** | Whether apps can **reach the network** (all apps, or some) | Whether a **device on that Wi-Fi** can reach the network |
| Mechanism | Standard: block screen. Protected: `setPackagesSuspended`. | Android `VpnService`: a local tunnel inside the phone. Packets for blocked traffic are dropped, and DNS queries are answered by our filter. **Traffic is never sent to our servers.** | Router firmware, DNS settings or a vendor cloud API |
| Works on mobile data | ✅ | ✅ | ❌ |
| Works on other Wi-Fi (school, friends) | ✅ | ✅ | ❌ |
| Works when the parent is abroad | ✅ | ✅ | Only with a cloud-managed router |
| Granularity | Per app | Whole device, per app (include/exclude list), per domain | Per device (by MAC address), per domain |
| Weak points | Standard: permission revocation | Standard: VPN can be disconnected; only one VPN can run at a time | Android MAC randomization; child switches to mobile data |
| Example | "TikTok blocked, WhatsApp allowed" | "Internet paused 22:00–07:00 except WhatsApp" | "No internet on home Wi-Fi after 22:00 for any device" |

**VPN design decision (important):** we do **not** build a full user-space router (tun2socks) in the MVP. It is battery-hungry, complex and risky. Instead we use two tunnel configurations:
- **Filter mode (normal):** route only our fake DNS IP plus known public DNS/DoH resolver IPs into the tunnel. Answer DNS ourselves (block, rewrite for safe search, or forward over DoH upstream). Drop direct DNS/DoH to public resolvers. All other traffic bypasses the tunnel → near-zero overhead.
- **Blackhole mode (internet paused / quota exhausted / sleep):** route `0.0.0.0/0` and `::/0` into the tunnel for every app except always-allowed apps (`addDisallowedApplication`) and drop the packets. In Protected Mode, the always-allowed apps also go on the lockdown allowlist (`setAlwaysOnVpnPackage(..., lockdownAllowlist)`, API 29+).

Switching modes rebuilds the tunnel, which takes under one second.

### 1.4 Google Play & platform policy constraints

| Topic | Constraint | Our approach |
|---|---|---|
| Stalkerware / monitoring policy | Monitoring apps must be marketed for parental or enterprise use, must not hide, and must show a persistent notification and icon. They must declare themselves via Play's monitoring-tool flag. | Fully transparent design (X2). Declare as a parental-control monitoring tool. |
| `VpnService` policy | Only allowed when VPN is core functionality. Parental control is an accepted use case. Requires a Play Console declaration and disclosure, and no unauthorized data collection. | Local-only VPN, documented in the privacy policy. Prominent in-app disclosure before the consent dialog. |
| Usage Access (`PACKAGE_USAGE_STATS`) | A special permission the user grants in Settings | Guided setup screen with deep link |
| Accessibility API | Restricted. Requires a declaration. Android 13+ "restricted settings" block it for sideloaded apps. | **Not used** in MVP. Possibly an opt-in fallback later. |
| `QUERY_ALL_PACKAGES` | Restricted permission | Avoided. `<queries>` for `MAIN/LAUNCHER` is enough. |
| Foreground service types (Android 14+) | Each foreground service needs a declared type with justification | Monitoring service: `specialUse` with Play justification. The VPN uses its own VPN service binding. To verify against current Play rules before submission. |
| Battery-optimization exemption | `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is restricted to specific use cases | Use the settings deep link (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`) plus OEM-specific guides |
| Exact alarms | `USE_EXACT_ALARM` is restricted to alarm/calendar apps | Not needed. The foreground service re-evaluates the policy on a ticker and on events. |
| Device Owner distribution | Android Management API terms are aimed at enterprises, so we build our **own DPC** (Device Policy Controller) inside the child app | QR provisioning downloads our signed APK from our HTTPS URL (checksum-verified). **Risk:** Google keeps steering towards AMAPI, so we track policy changes (§9). |
| Children's data laws | COPPA (US), GDPR + GDPR-K (EU, consent age 13–16 by country), UK Age Appropriate Design Code, LGPD (BR), and others | Guardian-consent flow, data minimization, regional hosting later, DPA/DPIA before launch |

---

## 2. Android implementation approaches compared

### 2.1 The options

| Approach | Description | Enforcement strength | Setup friction | Play-distributable | Verdict |
|---|---|---|---|---|---|
| **A. Standard app** | UsageStats + overlay block screen + local VPN + optional Device Admin | 🟡 Medium (bypassable, detectable) | Low: install, pair, grant 4–5 permissions | ✅ | **Ship** as "Standard Mode" |
| **B. Accessibility-driven app** | Reads other apps' screens to block content or buttons | 🟡 Fragile, varies by OEM and app version | Medium | ⚠️ restricted | **Reject** as the core mechanism |
| **C. Custom DPC as Device Owner** | Our app *is* the device's policy controller | ✅ Strong (OS-enforced) | High: factory reset + QR scan (~10 min, done once) | ✅ for updates; provisioning APK hosted by us | **Ship** as "Protected Mode" (recommended) |
| **D. Profile Owner (work profile)** | Controls only a separate profile | ❌ Child just uses the personal side | Medium | ✅ | **Reject** — wrong model for parental control |
| **E. Android Management API / third-party EMM** | Google-hosted device management | ✅ | High | ✅ | **Reject for now** — enterprise-oriented terms, less control, per-device dependency on Google |
| **F. Google Family Link integration** | Use Google's supervision | ✅ | Low | — | **Not possible** — no public API. We coexist with it. |
| **G. Router / DNS-only product** | Control at the network level | 🟡 home only | Medium | — | **Future add-on** |

### 2.2 Recommended: A + C in one APK

```
                 ┌─────────────────────────────┐
                 │  PolicyEngine (pure Kotlin) │  ← same logic in both modes
                 └──────────────┬──────────────┘
                                │ "what should be true now?"
                 ┌──────────────┴──────────────┐
                 │       Enforcer interface    │
                 └───────┬──────────────┬──────┘
            ┌────────────┘              └─────────────┐
  StandardEnforcer                           OwnerEnforcer (Device Owner)
  - overlay block screen                     - setPackagesSuspended
  - VPN (user consent)                       - always-on lockdown VPN
  - new-app detection                        - user restrictions
  - tamper detection                         - uninstall block, FRP policy
```

The child app detects at runtime whether it is Device Owner (`DevicePolicyManager.isDeviceOwnerApp`) and picks the matching enforcer. A Standard device can later be upgraded to Protected (this needs a factory reset).

### 2.3 Device enrollment strategy

**Standard Mode (existing phone):**
1. The parent taps "Add device" in the parent app. The server creates a **single-use enrollment token** (valid 15 min) and the app shows it as a QR code plus an 8-character code.
2. On the child's phone, install *FamilyGuard Child* from Play, then scan the QR code (Google code scanner, no camera permission needed) or type the code.
3. The device generates a **hardware-backed key pair in Android Keystore** and calls `POST /device/v1/enroll` with the token and its public key. The server binds the device to the child profile.
4. A guided permission wizard covers: notifications → Usage Access → Display over other apps → VPN consent → Device Admin (optional) → battery optimization → OEM autostart (Xiaomi/Oppo/Huawei, etc.). Each step shows a plain-language explanation that the child sees too.
5. The device fetches the policy, starts enforcement, and the parent app shows "Protected (Standard)" plus any missing permissions.

**Protected Mode (new or reset phone):**
1. The parent app generates a **provisioning QR code** containing: our DPC component name, APK download URL, APK signature checksum, Wi-Fi details (optional) and an `ADMIN_EXTRAS_BUNDLE` with the enrollment token.
2. On the reset phone's welcome screen, tap 6 times to open the QR scanner, then scan. Android downloads and installs FamilyGuard and makes it Device Owner.
3. Our app handles `GET_PROVISIONING_MODE` and `ADMIN_POLICY_COMPLIANCE` (required on Android 10+). It enrolls with the token, applies baseline restrictions and finishes setup.
4. Usage Access is granted during the setup wizard. Baseline restrictions stop the child from undoing it.
5. For development only: `adb shell dpm set-device-owner` on an emulator or a test phone with no accounts.

**Re-enrollment:** if a device is reset or reinstalled, the old device record is marked `retired` and the parent enrolls it again. Identity is never silently reused.

### 2.4 Parent application: technology choice

The parent app must run on **iPhone and Android**, because many parents (especially those working abroad) use iPhones. It is a dashboard: forms, lists, charts and push notifications, with no deep OS integration.

| Option | Pros | Cons |
|---|---|---|
| **React Native + Expo (TypeScript)** | One language with the NestJS backend. Shared API types generated from OpenAPI. Large ecosystem. OTA updates (EAS). The future web admin can reuse the React knowledge. | UI polish needs care. Native modules occasionally needed. |
| Flutter (Dart) | Excellent, consistent UI and charts; fast | A third language (Kotlin + TS + Dart). No type sharing with the backend. |
| Kotlin Multiplatform + Compose Multiplatform | Shares models with the child app; one language for Android work | iOS tooling less mature; smaller hiring pool; backend still TS |
| Native (Kotlin + Swift) | Best platform feel | Two parent apps to build and maintain — too expensive for a startup |

**Recommendation: React Native + Expo + TypeScript.** End-to-end type safety (backend ↔ parent app) removes a whole class of bugs, and one person can work across backend, parent app and admin web. *If you already know Flutter well, Flutter is an equally valid choice; tell me.*

### 2.5 Child application stack

Kotlin · Jetpack Compose (setup wizard, block screen, child "my rules" screen) · Hilt (DI) · Room (local policy and usage cache) · DataStore · WorkManager (periodic sync and upload; 15-min minimum) · a foreground service (real-time enforcement loop) · `VpnService` · `DevicePolicyManager` · `UsageStatsManager` / `NetworkStatsManager` · FCM · OkHttp/Retrofit + kotlinx.serialization · **minSdk 26 (Android 8.0)** for Standard Mode, with Protected Mode features gated per API level (most need 28–30+). Target SDK: latest required by Play.

---

## 3. Recommended system architecture

```
┌──────────────────────┐        HTTPS (REST, JSON)       ┌─────────────────────────────────────────┐
│  Parent App (RN/Expo) │ ─────────────────────────────▶ │          FamilyGuard API (NestJS)        │
│  iOS + Android        │ ◀── push (FCM / APNs via FCM) ─ │  modular monolith, stateless containers  │
└──────────────────────┘                                  │                                         │
                                                         │  modules: auth · families · children ·  │
┌──────────────────────┐   HTTPS (device API, signed JWT)│  devices · enrollment · policies ·      │
│  Child App (Kotlin)   │ ─────────────────────────────▶ │  commands · telemetry · reports ·       │
│  ┌─────────────────┐  │ ◀── FCM high-priority "poke" ── │  notifications · audit                  │
│  │ PolicyEngine    │  │                                 └───────┬───────────────┬─────────────────┘
│  │ Enforcers       │  │                                         │               │
│  │ VPN (local DNS) │──┼──▶ DoH upstream (family resolver)       ▼               ▼
│  │ Telemetry agg.  │  │                                 ┌──────────────┐ ┌───────────────────────┐
│  │ Room cache      │  │                                 │ PostgreSQL   │ │ Redis                  │
│  └─────────────────┘  │                                 │ (source of   │ │ presence TTL, BullMQ   │
└──────────────────────┘                                  │  truth)      │ │ jobs, rate limiting    │
                                                         └──────────────┘ └───────────────────────┘
                     ┌──────────────────────┐   ┌───────────────────────┐   ┌─────────────────────┐
                     │ Firebase Auth (parents)│   │ FCM (push)            │   │ Object storage       │
                     └──────────────────────┘   └───────────────────────┘   │ (blocklist bundles)  │
                                                                             └─────────────────────┘
```

### 3.1 Key design principles

1. **The device is autonomous.** It holds a signed, versioned **effective policy document** and enforces it offline: schedules, quotas, modes and time limits are all evaluated locally in the child's time zone. The server is the source of truth for *configuration*, not for real-time decisions.
2. **FCM is a doorbell, not a pipe.** Push messages only say "sync now". The device then pulls `GET /device/v1/policy` (ETag) and pending commands. FCM delivery isn't guaranteed and some regions lack Google Play services, so we add a WorkManager sync every 15 minutes plus a sync on each heartbeat. A WebSocket channel for near-instant commands while the service runs is planned for Phase 3.
3. **Commands are idempotent and acknowledged.** `device_commands` have states `pending → delivered → applied | failed | expired`. The parent UI shows "Waiting for device…" until `applied`.
4. **Edit normalized, ship compiled.** Parents edit normalized rules (apps, groups, modes, schedules). On every change the server compiles one **effective policy JSON** per child and increments `version`. It signs the policy with Ed25519, and each device verifies the signature.
5. **Minimum data.** Upload per-day aggregates (minutes per app, bytes per app, blocked counts), not raw event streams. No message content, keystrokes, screenshots or location in scope.
6. **Modular monolith first.** One NestJS deployable with strict module boundaries. Split into services later only if scale demands it (telemetry ingestion is the likely first one).
7. **Shared contract.** An OpenAPI spec generates the TypeScript client. The policy document has a JSON Schema plus **golden test vectors** that both the Kotlin engine and the server's "current state" preview must pass, so both sides agree on what "Study Mode is active now" means.

### 3.2 Hosting (initial)

Containers on a managed platform (Google Cloud Run or AWS ECS Fargate), managed PostgreSQL (Cloud SQL / RDS) with PITR backups, managed Redis, Secret Manager, and Cloud Monitoring/Sentry. Single region (EU or US, depending on your first market) with data-residency options later. Local development uses `docker-compose` (Postgres + Redis + API).

### 3.3 Proposed repository layout (monorepo)

```
familyguard/
├─ apps/
│  ├─ backend/            NestJS API (TypeScript)
│  ├─ parent-app/         React Native + Expo (TypeScript)
│  ├─ child-android/      Kotlin, Gradle multi-module
│  │   ├─ app/            UI, DI wiring
│  │   ├─ core-policy/    pure Kotlin policy engine (JVM unit-tested)
│  │   ├─ enforcement/    StandardEnforcer, OwnerEnforcer (DPC)
│  │   ├─ vpn/            VpnService, DNS parser/filter
│  │   ├─ telemetry/      usage & network aggregation
│  │   └─ data/           Room, API client, sync
│  └─ admin-web/          (Phase 5+)
├─ packages/
│  ├─ api-contract/       OpenAPI spec + generated TS client
│  └─ policy-schema/      JSON Schema + golden test vectors
├─ infra/                 docker-compose, IaC later
└─ docs/
```

---

## 4. Database design (PostgreSQL)

All IDs are UUIDv7 and all timestamps are `timestamptz` (UTC). Each child has an IANA time zone. Soft-delete is used where history matters. Each table is listed with its key columns and constraints.

### 4.1 Identity & family

```sql
users              (id, firebase_uid UNIQUE, email, display_name, locale, created_at, deleted_at)
families           (id, name, created_by → users, created_at)
family_members     (family_id → families, user_id → users, role ENUM('owner','guardian'),
                    created_at, PRIMARY KEY (family_id, user_id))
family_invitations (id, family_id, email, role, token_hash, expires_at, accepted_at, created_by)
guardian_consents  (id, family_id, child_id, user_id, consent_version, accepted_at, ip_country)
```

### 4.2 Children & devices

```sql
children           (id, family_id → families, name, avatar, birth_year, timezone TEXT NOT NULL,
                    created_at, deleted_at)
devices            (id, child_id → children, platform ENUM('android'), model, manufacturer,
                    os_version, app_version, mode ENUM('standard','protected'),
                    status ENUM('pending','active','retired'),
                    public_key BYTEA, fcm_token, last_seen_at, last_policy_version_applied,
                    permission_state JSONB,   -- {usageAccess:true, overlay:false, vpn:true, ...}
                    enrolled_at, retired_at)
enrollment_tokens  (id, child_id, token_hash UNIQUE, kind ENUM('standard','protected'),
                    expires_at, used_at, created_by)
device_events      (id, device_id, type ENUM('online','offline','vpn_revoked','permission_lost',
                    'permission_restored','clock_changed','app_installed','tamper_suspected',...),
                    payload JSONB, occurred_at, received_at)
```

### 4.3 Apps & policy configuration

```sql
app_catalog        (package_name PK, display_name, category_auto, is_system_essential BOOL,
                    curated_category, updated_at)                  -- global, curated by us
device_apps        (device_id, package_name, label, version, installed_at, first_seen_at,
                    removed_at, PRIMARY KEY (device_id, package_name))
app_groups         (id, family_id, name, icon, is_builtin BOOL)   -- "Social", "Games", "Education"
app_group_members  (group_id, package_name, PRIMARY KEY (group_id, package_name))

app_rules          (id, child_id, target_type ENUM('app','group'), target_id TEXT,
                    action ENUM('allow','block','limit','always_allow'),
                    daily_limit_minutes INT NULL, schedule_id NULL, mode_id NULL,
                    UNIQUE (child_id, target_type, target_id, mode_id))
schedules          (id, child_id, name, -- weekly recurring windows in child's local time
                    windows JSONB)  -- [{days:[1..5], start:"08:00", end:"14:00"}]
modes              (id, child_id, kind ENUM('study','sleep','free','custom'), name,
                    internet ENUM('allow','block','filtered'), web_profile_id NULL,
                    schedule_id NULL, priority INT)
mode_overrides     (id, child_id, mode_id NULL, -- NULL = "no mode" override
                    starts_at, ends_at, created_by)  -- manual "Study Mode for 2h"

internet_policies  (child_id PK, default ENUM('allow','block'), schedule_id NULL,
                    daily_quota_mb INT NULL, quota_scope ENUM('all','mobile_only'))
quota_adjustments  (id, child_id, local_date DATE, extra_mb INT, reason, created_by, created_at)
internet_pauses    (id, child_id, starts_at, ends_at NULL, created_by)

web_profiles       (id, family_id, name, safe_search BOOL, categories_blocked TEXT[])
web_rules          (id, child_id, domain TEXT, action ENUM('allow','block'),
                    UNIQUE (child_id, domain))

compiled_policies  (child_id, version BIGINT, document JSONB, signature BYTEA, created_at,
                    PRIMARY KEY (child_id, version))
```

### 4.4 Rule resolution order (evaluated on device, mirrored for UI preview)

1. **Essential system apps** (dialer, emergency, settings needed by Android, FamilyGuard itself) → always allowed.
2. **`always_allow`** rules (e.g. WhatsApp) → allowed, even while the device or internet is paused.
3. **Device pause** active → block everything else.
4. **Active mode**: a manual override has priority over a scheduled mode, and among scheduled modes the highest `priority` wins. The mode's rules apply.
5. **App rule**, then **group rule**. For conflicts at the same level, the most restrictive wins.
6. **Daily limit** reached → blocked until local midnight or until the parent grants extra time.
7. Otherwise → allowed (default), or blocked if the parent chose "block new/unknown apps".

### 4.5 Telemetry, commands, notifications, audit

```sql
usage_daily        (device_id, local_date DATE, package_name, foreground_seconds INT,
                    launches INT, blocked_attempts INT, PRIMARY KEY (device_id, local_date, package_name))
data_usage_daily   (device_id, local_date DATE, package_name, network ENUM('wifi','mobile'),
                    rx_bytes BIGINT, tx_bytes BIGINT,
                    PRIMARY KEY (device_id, local_date, package_name, network))
web_block_daily    (device_id, local_date, domain, count)  -- blocked only; no full history
device_commands    (id, device_id, type ENUM('sync','pause_device','resume_device','lock_now',
                    'pause_internet','resume_internet'), payload JSONB,
                    status ENUM('pending','delivered','applied','failed','expired'),
                    created_by, created_at, expires_at, acked_at, error)
child_requests     (id, child_id, device_id, type ENUM('more_time','unblock_app','approve_install'),
                    payload JSONB, status ENUM('pending','approved','denied'), decided_by, decided_at)
push_tokens        (id, user_id, token, platform, updated_at)
notifications      (id, user_id, family_id, type, payload JSONB, read_at, created_at)
audit_log          (id, family_id, actor_type ENUM('user','device','system'), actor_id,
                    action, target_type, target_id, metadata JSONB, created_at)  -- append-only
```

**Uploads are idempotent:** the device sends running totals for `(device, local_date, package)` and the server upserts them, so retries never double-count. **Retention (default):** daily aggregates for 13 months, device events for 90 days, audit log for 2 years. All periods are configurable and covered by the privacy policy.

Partitioning (`usage_daily` and `data_usage_daily` by month) waits until volume needs it.

---

## 5. API structure

REST + JSON, versioned under `/v1`. There are two separate API surfaces with separate auth guards.

### 5.1 Parent API — `Authorization: Bearer <Firebase ID token>`

Every route that touches a family resource checks membership in the `FamilyAccessGuard`. Postgres row-level security is planned as defence-in-depth for Phase 5.

```
GET    /v1/me                                   profile + families
POST   /v1/families                             create family
GET    /v1/families/:familyId
POST   /v1/families/:familyId/invitations       invite co-guardian
POST   /v1/invitations/:token/accept

GET    /v1/families/:familyId/children
POST   /v1/families/:familyId/children          (requires guardian consent payload)
GET    /v1/children/:childId                    profile + live status summary
PATCH  /v1/children/:childId
DELETE /v1/children/:childId                    (soft delete; device retire; data purge job)

POST   /v1/children/:childId/enrollment-tokens  {kind: standard|protected} → token + QR payload
GET    /v1/children/:childId/devices
GET    /v1/devices/:deviceId                    status, permission state, last seen
DELETE /v1/devices/:deviceId                    retire device
POST   /v1/devices/:deviceId/commands           {type: pause_device|resume_device|lock_now|sync}
GET    /v1/devices/:deviceId/commands/:cmdId

GET    /v1/children/:childId/apps               merged inventory of the child's devices + rules
PUT    /v1/children/:childId/app-rules          bulk upsert
GET    /v1/families/:familyId/app-groups
POST   /v1/families/:familyId/app-groups
PATCH  /v1/app-groups/:groupId                  incl. members

GET    /v1/children/:childId/modes
POST   /v1/children/:childId/modes
PATCH  /v1/modes/:modeId
POST   /v1/children/:childId/mode-override      {modeId|null, durationMinutes}
DELETE /v1/children/:childId/mode-override

GET    /v1/children/:childId/schedules  POST / PATCH / DELETE …

GET    /v1/children/:childId/internet           policy + today's usage + remaining quota
PUT    /v1/children/:childId/internet           default, schedule, quota
POST   /v1/children/:childId/internet/pause     {durationMinutes?}
DELETE /v1/children/:childId/internet/pause
POST   /v1/children/:childId/internet/quota-boost {extraMb}

GET    /v1/children/:childId/web                profile + rules
PUT    /v1/children/:childId/web

GET    /v1/children/:childId/reports/daily?date=YYYY-MM-DD
GET    /v1/children/:childId/reports/weekly?week=YYYY-Www
GET    /v1/children/:childId/requests           child's "more time" / "approve app" requests
POST   /v1/requests/:requestId/decision         {approve, extraMinutes?}

GET    /v1/notifications   POST /v1/notifications/:id/read
PUT    /v1/me/push-token
GET    /v1/children/:childId/offline-unlock-code   (see §9, challenge #8)
```

### 5.2 Device API — `Authorization: Bearer <device JWT>`

The device JWT is short-lived (≈1 h) and obtained with a challenge signed by the device's Keystore key.

```
POST /device/v1/enroll                 {enrollmentToken, publicKey, deviceInfo, mode} → deviceId
POST /device/v1/auth/challenge         → nonce
POST /device/v1/auth/token             {deviceId, nonce, signature} → JWT
GET  /device/v1/policy                 ETag / If-None-Match → signed compiled policy
POST /device/v1/policy/ack             {version, appliedAt, errors[]}
POST /device/v1/heartbeat              {permissionState, vpnState, batteryOpt, appVersion} → {serverTime, policyVersion, hasCommands}
GET  /device/v1/commands?status=pending
POST /device/v1/commands/:id/ack       {status: applied|failed, error?}
PUT  /device/v1/apps                   full inventory snapshot (diffed server-side)
POST /device/v1/usage                  batch of daily running totals (apps + data + blocks)
POST /device/v1/events                 batch of device_events
POST /device/v1/requests               child request (more time, unblock)
PUT  /device/v1/push-token
```

Cross-cutting rules: request validation (class-validator / zod), a consistent error envelope `{error: {code, message, details}}`, per-device and per-user rate limits (Redis), `Idempotency-Key` on POSTs that create commands, and OpenAPI generated from the code.

---

## 6. Android permissions & provisioning requirements

### 6.1 Child app — manifest permissions

| Permission | Type | Why | Mode |
|---|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | normal | API, VPN | both |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` (API 34+) | normal | Enforcement loop | both |
| `POST_NOTIFICATIONS` (API 33+) | runtime | Persistent "FamilyGuard is active" notification, alerts | both |
| `RECEIVE_BOOT_COMPLETED` | normal | Restart after reboot | both |
| `PACKAGE_USAGE_STATS` | **special access** (Settings) | Foreground app detection, screen time, `NetworkStatsManager` | both |
| `SYSTEM_ALERT_WINDOW` | **special access** | Block screen over apps; also exempts us from background-activity-launch limits | Standard |
| `BIND_VPN_SERVICE` (on our service) + VPN consent dialog | special consent | Internet pause, DNS filtering, quotas | both (auto-consented when Device Owner sets always-on) |
| `BIND_DEVICE_ADMIN` (on our receiver) | device admin activation | `lockNow`; makes uninstall a two-step process | Standard (optional) |
| Device Owner (via QR provisioning) | provisioning | All 🔒 features | Protected |
| `<queries>` for `MAIN/LAUNCHER` | manifest | Visible list of launchable apps | both |
| `ACCESS_WIFI_STATE` | normal | Wi-Fi vs mobile attribution (optional) | both |

**Deliberately not requested:** `QUERY_ALL_PACKAGES`, `BIND_ACCESSIBILITY_SERVICE`, `READ_PHONE_STATE` (avoid; to verify per API level for mobile data stats), `USE_EXACT_ALARM`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (we use the settings deep link instead), location, contacts, SMS, call log, camera (Google code scanner needs no camera permission).

### 6.2 Device Owner baseline restrictions (Protected Mode)

`DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY`, `DISALLOW_SAFE_BOOT`, `DISALLOW_FACTORY_RESET`, `DISALLOW_ADD_USER`, `DISALLOW_ADD_MANAGED_PROFILE`, `DISALLOW_DEBUGGING_FEATURES`, `DISALLOW_CONFIG_VPN`, `DISALLOW_CONFIG_PRIVATE_DNS` (API 29+), `DISALLOW_CONFIG_DATE_TIME`, `setUninstallBlocked(self)`, `setUserControlDisabledPackages(self)` (API 30+), always-on lockdown VPN, and FRP policy (API 30+, optional, parent's Google account).

Restrictions applied only when the policy asks for them: `DISALLOW_INSTALL_APPS`, `DISALLOW_UNINSTALL_APPS`, `setPackagesSuspended`.

Each restriction needs verification on our test-device matrix (Pixel, Samsung, Xiaomi, Oppo/Realme at minimum). OEM behaviour differs.

### 6.3 Parent app

`INTERNET`, push notifications (FCM; APNs on iOS through FCM), and optionally the camera if the *parent* app ever scans codes. No sensitive permissions.

---

## 7. MVP feature list (Phase 2) — with acceptance criteria

| ID | Feature | Acceptance criteria |
|---|---|---|
| M1 | Parent sign-up / login | Email + password and Google sign-in (Apple sign-in on iOS before the App Store launch). Email verification. Password reset. Firebase ID token verified by the API. |
| M2 | Family creation | First login creates a family with the user as `owner`. Name editable. (Co-guardian invites → Phase 3.) |
| M3 | Child profiles | Create/edit/delete a child with name, avatar, birth year and **time zone** (defaults to the parent's, editable). A guardian-consent checkbox with a versioned text is stored. |
| M4 | Device enrollment — Standard | Parent generates a QR code or code. The child app enrolls, runs the permission wizard, and the device appears as *Active*, showing any missing permissions. |
| M5 | Device enrollment — Protected | QR provisioning on a reset device or emulator makes us Device Owner and applies the baseline restrictions. Verified on at least 1 Pixel + 1 Samsung. |
| M6 | Device status | Online/last-seen, app version, mode (Standard/Protected), permission health, last policy version applied. |
| M7 | Policy sync | A parent change produces a new compiled policy. The device receives an FCM poke, fetches the policy and acks it, and the parent UI shows *Applied* (target p50 < 10 s when online). It falls back to the 15-min sync. Signature verified on the device. |
| M8 | App inventory | Launchable apps with icon/label, updated on install/uninstall. |
| M9 | App block/allow/always-allow | Standard: block screen within ~1 s of launch. Protected: app suspended. Always-allow is honoured during pauses. |
| M10 | Pause internet (whole child) | Quick button with duration. Blackhole VPN, except always-allowed apps. Resumes automatically when it expires (even offline). |
| M11 | Pause device / resume | Standard: full-screen block. Protected: suspend non-essential apps. Phone and emergency calls always work. |
| M12 | Basic usage monitoring | Today's screen time per app and total. Today's data use per app (Wi-Fi/mobile). Uploaded every 15 min. |
| M13 | Tamper & offline alerts | Push to the parent for: VPN revoked, permission lost, device offline > N min (configurable, default 30), new app installed. |
| M14 | Child transparency screen | The child app shows "Your rules today", what is blocked, and why. Persistent notification. |
| M15 | Security baseline | TLS only, device key-pair auth, family-scoped authorization on every endpoint, audit log of parent actions, rate limits. |

**Explicitly *not* in the MVP:** quotas, schedules, modes, website filtering, weekly reports, co-guardians, iOS child, router integration, admin dashboard, subscriptions.

---

## 8. Development roadmap (realistic)

Estimates assume **1 full-time senior developer assisted by me**. Halve the calendar time roughly with 2–3 developers. These are ranges, not promises; Android device testing is where schedules usually slip.

| Phase | Content | Estimate |
|---|---|---|
| **1. Research & architecture** | This document · approval · spike: DPC QR provisioning on a real device · spike: DNS-only VPN on 3 OEMs | 1–2 weeks |
| **2a. Foundations** | Monorepo, CI, docker-compose, NestJS skeleton, DB migrations, Firebase auth, OpenAPI pipeline, Android project modules, RN app shell | 2 weeks |
| **2b. MVP core** | M1–M8 (accounts, family, children, enrollment both modes, status, policy sync, inventory) | 4–5 weeks |
| **2c. MVP enforcement** | M9–M15 (blocking, pauses, usage, alerts, transparency, security baseline) · internal alpha on family devices | 4–5 weeks |
| **3. Advanced controls** | Schedules, daily data quotas + boosts, app time limits, Study/Sleep/Free/Custom modes, website filtering + safe search, child "ask for more time", co-guardians, offline unlock code, WebSocket fast channel | 6–8 weeks |
| **4. Analytics** | Daily/weekly reports, history, charts, notification centre, family activity dashboard | 3–4 weeks |
| **5. Production** | Security review + pen test, RLS, threat model, load tests, monitoring/alerting, Play policy declarations & review, privacy policy / DPIA / COPPA-GDPR-K review with a lawyer, store listings, docs, closed beta | 4–6 weeks |
| | **Total to public beta** | **≈ 6–8 months** |

Work is broken into small tasks with IDs in [`docs/TASKS.md`](TASKS.md), which I will keep up to date.

---

## 9. Biggest technical challenges & solutions

| # | Challenge | Why it is hard | Solution |
|---|---|---|---|
| 1 | **Enforcement on non-Device Owner phones** | Every Standard Mode mechanism can be revoked by a determined child | Be honest in the UI. Detect and alert on every revocation. Make Protected Mode the recommended path with a great setup guide (video, step by step). Sell "upgrade to Protected". |
| 2 | **Device Owner setup friction** | Requires a factory reset; parents abroad can't do it themselves | A simple QR flow that a relative can follow in under 10 min. Recommend doing it when buying a new phone. Later: reseller zero-touch partnerships. |
| 3 | **Custom DPC policy risk** | Google is steering device management towards the Android Management API | Isolate DPC code behind the `Enforcer` interface so we could switch to another mechanism. Track Android Enterprise announcements. Keep Standard Mode viable. |
| 4 | **OEM background killing** (Xiaomi, Huawei, Oppo, Vivo, Samsung) | Services killed or delayed → enforcement gaps | Foreground service plus OEM-specific setup steps. Device Owner apps get stronger exemptions. A "health" check reported in each heartbeat. A device test matrix. |
| 5 | **Google Play approval** | VPN, monitoring and usage-stats declarations; foreground service type justification | Transparent design from day 1. Prepare declarations and a demo video early. Keep the Accessibility API out. Submit to an internal track early (Phase 2c) to surface policy problems early. |
| 6 | **Remote commands across countries** | FCM not guaranteed; Doze; no Google Play services on some devices (e.g. Huawei) | Pull-based sync as the backbone, FCM as a hint, a WebSocket channel while the service runs (Phase 3), commands with expiry and acks. The UI shows the true command state. |
| 7 | **Quota accuracy & multi-device** | Stats lag; devices offline independently | Measure with `NetworkStatsManager` every ~30–60 s while active. The server allots each device its remaining share. A small overrun is tolerated and documented. Enforcement is local. |
| 8 | **Parent abroad, child device offline** | A parent can't unlock or give extra time remotely without connectivity | **Offline unlock code:** a TOTP-style 6-digit code derived from a per-device secret created at enrollment. The parent app shows it (even offline), the child enters it, and the device grants N minutes. Rate-limited, and logged once back online. |
| 9 | **DNS filtering bypass** | In-app DoH, VPN apps, hard-coded IPs, Private DNS, browsers' secure DNS | Drop traffic to known public resolver IPs. Device Owner locks Private DNS and VPN config. Block VPN/proxy apps as an app category. Clearly state that filtering is domain-level. |
| 10 | **Time & time zones** | Parent and child in different countries; clock tampering | All schedules are stored in the *child's* time zone and evaluated on the device. Server time is supplied with each heartbeat. Clock changes are detected. Device Owner locks date/time. The parent UI shows times in the child's zone with the parent's equivalent. |
| 11 | **Policy consistency (server preview vs device)** | Two implementations of the rule engine can drift | One JSON Schema plus shared golden test vectors run in both the Kotlin and TS test suites in CI. |
| 12 | **Children's privacy compliance** | COPPA, GDPR-K, AADC, regional laws | Data minimization (aggregates only), guardian-consent records, child-facing transparency, retention limits, deletion on request, encryption at rest, a DPIA, and legal review before launch. |
| 13 | **Hidden profiles** (Private Space, secondary users, work profile) | Apps there are invisible to a Standard Mode app | Device Owner blocks them. Standard Mode detects extra profiles where possible and warns the parent. |
| 14 | **Android fragmentation (8 → 16)** | API differences, OEM quirks | Feature flags per API level, a minimum supported version, emulator CI plus a physical test matrix, and crash reporting. |
| 15 | **Security of a high-value target** | A compromised parent account can control a child's phone | MFA option, re-authentication for destructive actions, device-bound keys, signed policies, strict family scoping, an audit log, and a pen test before launch. |

---

## 10. Questions for you (only the essential ones)

1. **Parent platform:** do parents need an **iPhone** parent app at launch? (I'm assuming *yes*, which drives the React Native recommendation.)
2. **Your stack experience:** are you more comfortable in TypeScript, Kotlin or Dart? Who will write code besides me?
3. **Target devices & markets:** which countries launch first? Will most children have **new phones** (Protected Mode is easy) or **existing phones** (Standard Mode)? Are Huawei or other non-Google-Play-services devices important?
4. **Distribution:** is Google Play distribution required for the child app from day 1? (I'm assuming yes for Standard Mode; Protected Mode installs from our signed APK URL.)

Assumptions I'll proceed with if you don't object: Firebase Auth, NestJS + PostgreSQL + Redis on a managed cloud, React Native/Expo parent app, Kotlin child app with both Standard and Protected modes, EU or US single-region hosting.

---

**Next step:** once you approve (or change) this design, I start **Phase 1 spikes** (DPC provisioning and DNS-only VPN proofs on real devices), then **Phase 2a foundations**, using the task list in `docs/TASKS.md`.
