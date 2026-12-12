# FamilyGuard — Handover (status as of 2026-11-29)

> **For teammates and their Claude:** this file says what exists, how it was built, what is verified, and what is left. Short instructions for Claude are in `CLAUDE.md`.

## ملخص بالعربي

- **FamilyGuard** نظام رقابة أبوية من 3 أجزاء: **تطبيق أندرويد** على موبايل الطفل، و**لوحة تحكم** للأب بتفتح من المتصفح، و**سيرفر** في النص بينهم.
- **اللي شغال ومتجرّب على موبايل حقيقي (سامسونج A56):** الربط بالـQR، حظر التطبيقات، إيقاف النت، تقارير الاستخدام، حظر المواقع الإباحية، تسجيل أسماء المواقع اللي اتحاول فتحها، والأيقونات.
- **اللي متجرّب بالاختبارات الآلية بس (لسه مااتجرّبش على موبايل):** الوقت المحدد لكل تطبيق، باقة النت اليومية، إيقاف الموبايل، تنبيهات الانقطاع والريستارت، الحماية من الإلغاء، البحث الآمن، وإلغاء التثبيت عن بعد.
- **الجهاز الجديد:**
  1. فكّ الملف المضغوط في مسار **من غير حروف عربي**.
  2. دبل كليك على `SETUP-New-PC.bat` (أول مرة بس، بينزّل حوالي 1 جيجا).
  3. دبل كليك على `START-FamilyGuard.bat`.
- **فاضل:** مواعيد المذاكرة والنوم، و"اطلب وقت زيادة"، والنقل على سيرفر حقيقي بدومين وHTTPS، والتجهيز للنشر على Google Play، ونسخة آيفون.

---

## 1. Architecture

```
 Parent (browser, PWA)                 FamilyGuard API (NestJS, Node 20+)              Child phone (Android 8+)
 React + Vite dashboard  ──HTTPS/HTTP──►  /v1/*      parent API (JWT)        ◄──── /device/v1/* (device token)
 AR (RTL, default) + EN                   /download/* APK                           EnforcementService (foreground)
                                           /v1/icons/* app icons                     ├─ 1 s: foreground app → overlay block
                                          PostgreSQL 17 (SQL migrations)            ├─ 20 s: fetch policy (ETag)
                                                                                    ├─ 30 s: usage/data stats, internet decision
                                                                                    ├─ 60 s: heartbeat (+ queued events)
                                                                                    └─ 5 min: upload usage; apps+icons when changed
                                                                                   FamilyGuardVpnService (local only)
                                                                                    ├─ BLACKHOLE: internet paused / quota used
                                                                                    └─ FILTER: DNS filter (lists, SafeSearch, 1.1.1.3)
```

Key principles:
- **The phone is autonomous.** It caches a versioned policy document and enforces it offline. The server only stores configuration and reports.
- **Pull, not push.** The phone polls every 20 s, so no Firebase account is needed yet.
- **Transparency.** The child sees their rules and a persistent notification, and is warned when protection is switched off. Nothing is hidden.
- **Privacy.** Only aggregates are uploaded: minutes per app, bytes per app, and the names of **blocked** websites. Normal browsing history, messages and photos are never collected.

Full design: `docs/01-phase1-architecture.md` (read the "Revision 2" table first) and `docs/02-platform-and-store-study.md` (Android vs iOS, store policies, laws).

## 2. Feature status

Legend: ✅ verified on the owner's real phone · 🧪 automated tests only · ⚠️ coded, untested

| Feature | Status | Where |
|---|---|---|
| Parent accounts (email + password, scrypt, JWT + rotating refresh tokens with reuse detection) | 🧪 (+ used daily in browser) | `backend/src/auth` |
| Family / children / guardian consent record, per-child time zone | ✅ | `backend/src/children` |
| Parent sign-in with Google (web button; app 0.4+ native Credential Manager). Same-email password account is linked and its password removed | ✅ web (owner, 2026-12-03) · ⚠️ in-app untested | `backend/src/auth/google.service.ts`, `GoogleButton.tsx`, `ui/GoogleSignIn.kt` |
| Link a child's phone with the child's own Gmail (parent adds it on the child profile; app 0.5+ "Sign in with Google") | ✅ (owner's phone, 2026-12-03) | `device-api` `enroll/google`, `ChildGoogleCard.tsx`, `ui/MainActivity.kt` |
| Platform-owner admin site at `/admin` (separate from the parent dashboard and the app; Google sign-in only; access = `ADMIN_EMAILS`, set in the Dockerfile): totals, sign-ups chart, families, router models | ✅ (owner, 2026-12-04) | `components/AdminApp.tsx`, `pages/Admin.tsx`, `backend/src/admin/` |
| Light / dark theme (default follows the phone; choice in Settings, passed to native screens) | ⚠️ new (app 0.7.0) | `dashboard/src/theme.ts`, `ui/FgTheme.kt` |
| Router section redesign (app 0.9.0): always-dark modern UI with vector icons; router card -> sign in once (Keystore) -> control tiles (Wi-Fi name/password/hide, devices + block, family DNS, speed limit, restart) that run in the background with an in-screen result; router page only as a fallback after a failure; no "unsupported" wall, no Router Lab (removed by owner). D-Link DWR / Realtek Boa adapter (`RealtekBoaAdapter.kt`: HMAC-MD5 challenge login, form replay + read-back; Wi-Fi, hide, MAC block, reboot; DNS and speed limit not yet). Speed test: 4 streams, Cloudflare 25 MB pieces + OVH/Hetzner fallback, ping to 8.8.8.8, animated gauge. Ping: Facebook, YouTube, Messenger, PUBG (estimated via AWS me-central-1). Owner router: DWR-M920 fw 1.1.25 (has public CVEs: advise update) | ⚠️ adapter tested only against a fake router in unit tests; not yet on the real DWR-M920. ZTE/Huawei/TP-Link: no adapter yet (need real units) | `router/RouterActivity.kt`, `RouterToolScreens.kt`, `RouterUi.kt`, `RealtekBoaAdapter.kt`, `HtmlForms.kt` |
| Router 0.10.0: eye icon on router password; login saved encrypted (Keystore) and used for automatic sign-in; "edit router login" button, and a prompt if the saved password stopped working. Devices: "Cut internet" / "Restore internet" with a confirmed state (read back); no fallback button there; routers without an adapter show the Wi-Fi scan list without buttons. Silent router report now carries gateway, login path and the login page SHAPE (`RouterPageMap.kt`: form actions, field names/types, paths; never values). Admin > Routers: "New router models that need support" (homes per model, page shape, copy JSON); overview tile | ⚠️ untested on phone. Cut/restore works only where an adapter exists (D-Link DWR / Realtek Boa so far); other brands need a real unit (CLAUDE.md rule) | `RouterActivity.kt`, `RouterPageMap.kt`, `router-reports.controller.ts`, `admin.controller.ts`, `Admin.tsx`, migration 010 |
| Router 0.11.0 (after owner test of 0.10.0 on DWR-M920: sign-in OK, device list from the router OK, cut failed because no `formWlAc` page): cut/restore now uses the router MAC filter (`/boafrm/formFilter`, internet block for Wi-Fi and cable) first, finds its page by name list or by reading the admin menu (`RouterCrawler.kt`, read-only, skips action pages), falls back to the Wi-Fi ACL; read-back required. After sign-in the app silently sends the admin page map (paths, forms, field names/types; never values) to `POST /v1/router-reports/admin-map`; admin Routers table has a copy button per model (migration 011) | ⚠️ untested on the real router; if the DWR-M920 MAC filter uses other field names, read its admin map in the admin panel and adjust | `RealtekBoaAdapter.kt`, `RouterCrawler.kt`, `RouterReport.kt` |
| 30-day free trial per family, one trial per phone (hash of Android ID); admin sees trial / paid / ended counts, sets the price, marks families paid; estimated monthly income. **No lock-out yet** (waits for Google Play billing) | ⚠️ new | `migrations/009_trial_subscriptions.sql`, `admin.controller.ts` |
| Website first screen: parent / child choice; child path offers the APK. Public `/privacy` and `/terms` | ✅ (browser) | `pages/Welcome.tsx`, `GetApp.tsx`, `Legal.tsx` |
| QR pairing (download QR + pairing QR `familyguard://pair?s=&c=`), manual fallback, deep link with confirm | ✅ | `dashboard/.../DevicesTab.tsx`, `android/.../ui/MainActivity.kt`, `data/PairingLink.kt` |
| App inventory + real icons, essential apps hidden, system tools collapsed | ✅ | `usage/Collectors.kt` (`AppCatalog`), `backend/src/icons`, `AppsTab.tsx` |
| Block app (overlay) | ✅ | `block/BlockOverlay.kt`, `policy/PolicyEngine.kt` |
| Always-allowed apps | 🧪 | PolicyEngine |
| Daily time limit per app | 🧪 | PolicyEngine + `usage/Collectors.kt` |
| Pause internet (VPN blackhole, except always-allowed) | ✅ | `vpn/FamilyGuardVpnService.kt` |
| Pause device | 🧪 | PolicyEngine |
| Daily data quota (NetworkStatsManager) + "quota reached" alert | 🧪 | `EnforcementService.applyInternet` |
| Screen time + data usage reports (day / 7 days) | ✅ | `backend/src/reports`, Overview/Internet tabs |
| **Website filtering**: adult/malware filter (Cloudflare for Families 1.1.1.3) | ✅ | `vpn/WebFilter.kt`, `vpn/Dns.kt`, `vpn/Packets.kt` |
| Parent's block / allow lists (domain incl. subdomains, link normalization) | 🧪 | `backend/src/web` |
| SafeSearch (Google / YouTube restricted / Bing / DDG via official hostnames) | 🧪 | `WebFilter.safeSearchTarget` |
| Blocked-site names + counts (grouped by site) + instant "tried to open" alert | ✅ names recorded on phone · 🧪 grouping + alert | `web_block_daily`, `device-api` usage upload |
| Offline alerts (per-child threshold, 2nd alert at 24 h, reason guess: shutdown / battery / unknown) | 🧪 | `notifications.service.ts` |
| Reboot recovery (BOOT_COMPLETED + QUICKBOOT, boot detection, watchdog worker) | 🧪 (one reboot test done earlier) | `service/Background.kt`, `DeviceHealth.kt` |
| Optional uninstall protection (device admin) + "switched off" alert | 🧪 (owner hit it when uninstalling) | `owner/Owner.kt` |
| Remote "uninstall from the phone" (admin off + system uninstall dialog; one tap on phone) | ⚠️ new | `service/SelfRemoval.kt`, `POST /v1/devices/:id/uninstall` |
| Alerts: permission lost, VPN revoked, clock changed, new app, device enrolled/online/rebooted | 🧪 | |
| Protected Mode (Device Owner: package suspension, baseline restrictions) | ⚠️ never run | `owner/Owner.kt` |
| Accessible UI: Cairo font, text-size setting, bottom nav, status sentence, dialogs/toasts | ✅ | dashboard |
| One-click scripts: setup, start (auto-restarts stale server), tests, APK build | ✅ on owner PC · setup download path ⚠️ untested on a fresh PC | `scripts/` |

## 3. How to run on a new PC

1. Unzip **into a path without Arabic characters**, e.g. `C:\Projects\FamilyGuard` (spaces are OK).
2. Install **Node.js LTS** if missing (https://nodejs.org).
3. Double-click `SETUP-New-PC.bat`. It downloads JDK 21 (Microsoft), Android command-line tools + SDK 35, Gradle 8.11.1 and PostgreSQL 17 (portable) into `C:\FamilyGuardTools` and verifies the checksums. This accepts the Android SDK license. Needs about 6 GB free.
4. Double-click `START-FamilyGuard.bat`. On first run it creates `apps/backend/.env` with **new random secrets** and a **new empty database**, then opens `http://localhost:8080`.
5. Allow Node.js in the Windows Firewall (Private networks) so phones on the same Wi-Fi can connect.
6. To build the phone app, double-click `BUILD-APK.bat` → `release\FamilyGuard-Child.apk` (served at `/download/`).

Each PC has its **own database**. Accounts and children made on the owner's PC are **not** in the zip, by design (privacy and secrets).

## 4. Data model (PostgreSQL, migrations 001–005)

`users`, `refresh_tokens`, `families`, `family_members(role)`, `children(timezone, policy_version, offline_alert_minutes)`, `guardian_consents`, `child_controls(pauses, quota, web_adult_filter, web_safe_search)`, `pairing_codes`, `devices(mode, status, secret_hash, permission_state, battery, uninstall_protection, last_seen/boot/shutdown, uninstall_requested)`, `device_apps(kind, icon_hash)`, `app_icons(hash→png)`, `app_rules`, `web_rules`, `usage_daily`, `data_usage_daily`, `web_block_daily`, `device_events`, `notifications`, `audit_log`.

Add schema changes as new files `migrations/00N_name.sql`. Never edit applied migrations.

## 5. API overview

- **Parent** (`Authorization: Bearer <JWT>`):
  - `/v1/auth/*`, `/v1/me`
  - `/v1/families/:id/children`, `/v1/children/:id` (+ `/policy`, `/apps`, `/apps/:pkg/rule`, `/internet/*`, `/device/pause`, `/settings`, `/usage`, `/usage/week`, `/web`, `/web/settings`, `/web/rules`, `/pairing-codes`, `/devices`)
  - `/v1/devices/:id` (DELETE = unlink), `/v1/devices/:id/uninstall`, `/v1/notifications`, `/v1/server-info`, `/v1/icons/:sha256`
- **Device** (`Authorization: Device <id>.<secret>`): `/device/v1/enroll`, `/policy` (ETag), `/heartbeat`, `/apps`, `/icons`, `/usage`, `/events`. Error codes `DEVICE_RETIRED` and `DEVICE_UNINSTALL` make the app unlink or remove itself.

## 6. Decisions log (why things are the way they are)

| Decision | Reason |
|---|---|
| Web dashboard instead of a parent mobile app (for now) | Zero app-store work; works on iPhone and Android today; a store app can reuse the API later |
| Own auth instead of Firebase | No external accounts needed for testing |
| Polling instead of FCM | Works without Firebase; 20 s latency is fine for now |
| Standard Mode first; Device Owner coded but untested | Owner won't factory-reset a phone; Protected Mode needs it |
| No Accessibility service, no hidden monitoring | Play policy, fragility, ethics |
| DNS-only VPN for website filtering (not a full traffic proxy) | Tiny battery/speed cost; domain-level filtering is the honest limit with HTTPS |
| Cloudflare for Families (1.1.1.3) for adult filtering | Free, maintained, verified to block from the owner's network (Egypt) |
| Shared test signing key in the repo | Teammates' APKs install as updates; the release key will be separate and secret |
| Portable tools in `C:\FamilyGuardTools` | Avoid spaces in paths; nothing installed system-wide; easy to delete |

## 7. Known limitations (tell the owner honestly)

- Standard Mode cannot prevent uninstalling, force-stopping or factory reset. It can only detect and alert. Silent remote uninstall is impossible on Android without Device Owner: one tap on the phone is needed.
- Website filtering works at domain level only (not single pages). No filter catches 100% of sites. A "Private DNS" provider set on the phone or a third-party VPN app bypasses it (the dashboard warns about Private DNS, and a VPN takeover triggers an alert).
- Alerts show in the dashboard only. Push notifications to the parent's phone need HTTPS (after deployment) plus Web Push or FCM.
- Local Wi-Fi only until the server is deployed: phone and PC must share a network.
- Android 13+ "restricted settings": on sideloaded installs the device-admin switch shows "Controlled by restricted setting". The user must enable "Allow restricted settings" from the app-info ⋮ menu first (TROUBLESHOOTING-AR #10). App versions built before 2026-11-29 14:08 don't understand `DEVICE_UNINSTALL`: they keep enforcing until updated.
- Samsung/Xiaomi battery managers can kill background work. The setup screen asks for "unrestricted battery", and `TROUBLESHOOTING-AR.md` lists the steps per manufacturer.

## 8. What's left (priority order; see docs/TASKS.md)

1. Owner phone tests for the 🧪 items above (`docs/guides/TESTING-AR.md`, tests 1–34).
2. **Schedules / modes**: Study and Sleep modes with weekly time windows, evaluated on the phone in the child's time zone. Extend `Policy` + `PolicyEngine`, plus a new tab.
3. "Ask for more time" button on the block screen → parent approves or denies → temporary rule.
4. **Deployment** to the owner's server + domain: Docker or systemd, Caddy or Nginx with Let's Encrypt HTTPS, `PUBLIC_URL`, backups (pg_dump cron), monitoring. Ask the owner for the server OS and specs first.
5. Push alerts (Web Push after HTTPS; FCM needs a free Firebase project that the owner must create).
6. Security hardening before release: Keystore-backed device keys and signed policies, Postgres RLS, CSP, rate limiting in Redis, a password reset email provider.
7. Store readiness: release signing key (secret), targetSdk bump, Play declarations (VPN, monitoring tool, device admin), privacy policy and terms with a lawyer (Egypt PDPL 151/2020, COPPA, GDPR-K), a closed test with 12 testers.
8. iOS child app (Screen Time APIs, Family Controls entitlement, needs a Mac and an Apple Developer account).

## 9. How we work (team agreement)

- Each feature ships with tests (backend e2e, Android JVM for pure logic, dashboard translation parity). Run all suites before handing back.
- Update `docs/TASKS.md` and this file's status table when something changes status.
- Owner-facing guides are in Arabic (`docs/guides/*-AR.md`). Update `TESTING-AR.md` with click-by-click steps for every new feature.
- There is no git history yet: the owner hasn't asked for commits. When the team starts using git, make the first commit from this snapshot.
