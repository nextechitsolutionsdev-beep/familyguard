# FamilyGuard — Task Tracker

Status: `[x]` done (implemented + automated tests pass) · `[~]` built, waiting for real-phone test · `[ ]` pending · `[!]` blocked.
A feature is only "working" after it passes on a real phone (owner rule).

## Phase 1 — Research & Architecture
- [x] P1-01 Feasibility, architecture, DB, API, permissions, roadmap → `docs/01-phase1-architecture.md` (+ Revision 2)
- [x] P1-02 Owner approval (2026-11-28)
- [x] P1-08 Android vs iOS + store/legal study → `docs/02-platform-and-store-study.md`
- [ ] P1-03 Spike: Device Owner QR provisioning (needs a phone that can be factory-reset — owner decision, not now)

## Phase 2a — Foundations
- [x] P2-01 Project structure, .gitignore, git repo initialised (nothing committed yet)
- [x] P2-02 Toolchain in `C:\FamilyGuardTools` (JDK 21, Android SDK 35, Gradle 8.11.1, PostgreSQL 17.7) — checksums verified
- [x] P2-03 One-click start (`START-FamilyGuard.bat`): secrets, DB init, build, run, open browser
- [x] P2-04 SQL migrations + runner (advisory lock, transactional)
- [x] P2-05 Own email/password auth (scrypt, JWT + rotating refresh tokens, reuse detection, rate limits)

## Phase 2b/2c — MVP
- [x] P2-10 Family + child profiles with guardian consent record and time zone
- [x] P2-11 Pairing codes (single-use, 15 min) + device enrollment
- [x] P2-12 Policy compile/version/ETag; device ack via heartbeat; "applied" indicator in dashboard
- [x] P2-13 Parent dashboard (AR default RTL + EN, mobile responsive, PWA): family, child overview, apps, internet, devices, alerts, settings
- [x] P2-14 Usage + data reports API (daily, 7-day)
- [x] P2-15 Alerts: enrolled, offline/online, permission lost, VPN revoked, clock changed, new app, quota reached
- [x] P2-16 APK served at `/download/FamilyGuard-Child.apk`
- [~] P2-20 Child app onboarding (language, transparency, link, permissions wizard, "My rules today")
- [~] P2-21 App blocking (overlay) — Standard Mode
- [~] P2-22 Daily app time limits
- [~] P2-23 Internet pause (local VPN) + always-allowed exceptions
- [~] P2-24 Daily data quota enforcement
- [~] P2-25 Device pause
- [~] P2-26 Usage & data collection + upload; app inventory
- [~] P2-27 Boot restart + watchdog; offline enforcement from cached policy
- [~] P2-28 Protected Mode code (package suspension, baseline restrictions) — **untested, needs Device Owner**

## Iteration 2 (2026-11-29) — pairing, reliability, UX
- [x] I2-01 QR pairing: dashboard shows download QR + pairing QR (`familyguard://pair?s=&c=`), `PUBLIC_URL` support
- [~] I2-02 Child app opens on scan screen, auto-launches Google code scanner (no camera permission); manual fallback; deep link with confirm
- [~] I2-03 Reboot: BOOT_COMPLETED + QUICKBOOT, boot-time detection → "phone restarted" alert, network-constrained catch-up sync, watchdog does direct sync if service can't start
- [~] I2-04 Shutdown signal → offline reason "switched off"; battery level in heartbeat → reason "battery"
- [x] I2-05 Two-stage offline alerts (per-child threshold 15 min–12 h, then 24 h "may have been removed"), back-online with duration
- [~] I2-06 Optional uninstall protection (device admin) + instant "protection switched off" alert
- [x] I2-07 Dashboard redesign: Cairo font, larger text, text-size setting, labels on icons, bottom nav on phones, status sentence per child, friendly dialogs/toasts
- [~] I2-08 Child app visual refresh (larger text, calm colors, numbered permission steps)
- [x] Tests: backend 48/48, Android JVM 20/20 + live contract test, dashboard 3/3

## Iteration 3 (2026-11-29) — app icons + website filtering
- [x] I3-01 App icons (content-addressed PNG upload, cached forever), essential apps hidden, system tools collapsed
- [x] I3-02 Website filtering backend: adult filter, safe search, block/allow lists (domain normalization), blocked-attempt log
- [~] I3-03 DNS filter in local VPN (FILTER mode): parent lists, SafeSearch rewrite, Cloudflare for Families (1.1.1.3), public-DNS bypass routes, blocked counts
- [x] I3-04 Dashboard "Websites" tab (switches, lists, attempts, private-DNS warning)
- [x] Tests: backend 54/54, Android JVM 27/27 + live contract (web rules + blocked log), dashboard 3/3; verified 1.1.1.3 blocks adult domains from the owner's network

## Iteration 4 (2026-11-29) — alerts, remote uninstall, team handover
- [x] Blocked-site names verified on the owner's phone; grouping by site + instant "tried to open" alert; upload within ~30 s
- [x] Opening the child app forces a full refresh (rules, app list + icons, usage)
- [~] Remote "uninstall from the phone" (device turns protection off and opens the system uninstall dialog)
- [x] START detects and restarts an outdated running server
- [x] Team package: SETUP-New-PC.bat (official tool downloads + checksums), PACKAGE-For-Team.bat, CLAUDE.md, HANDOVER.md, shared test signing key; verified by building and testing from a fresh unzip
- [x] Tests: backend 56/56, Android 28/28 (incl. live contract), dashboard 3/3

## Iteration 5 (2026-12-03) — production deployment
- [x] Dockerfile + Dokploy deploy; https://guard.nextechitsolutions.com live (Cloudflare proxy), migrations 001-005 applied
- [x] Production verified: health, dashboard, APK download, live contract test
- [ ] Owner: create parent account on production, pair the phone over mobile data (not home Wi-Fi)
- [ ] Rate limiter client IP behind Cloudflare (trust 2 hops / CF-Connecting-IP)
- [ ] Database backups configured in Dokploy (needs S3-compatible destination)
- [ ] Google sign-in (parent) + child linking by child's Gmail + parent/child role in one app (owner's requested design)

## Next (after owner's phone test results)
- [ ] Fix issues found in `docs/guides/TESTING-AR.md` run
- [ ] Phase 3: schedules (study/sleep), modes, website/DNS filtering + safe search, child "ask for more time", offline unlock code, co-guardians
- [ ] Faster command delivery (WebSocket / FCM — FCM needs a free Firebase project)
- [ ] Password reset by email (needs email provider account)
- [ ] Phase 5: deploy to owner's server + domain (HTTPS, backups, monitoring) — ask server OS/specs then
- [ ] Phase 5: Keystore-backed device keys, signed policies, CSP, Postgres RLS, release signing, Play declarations, privacy policy (lawyer)
- [ ] Raise targetSdk to Play's required level before submission
