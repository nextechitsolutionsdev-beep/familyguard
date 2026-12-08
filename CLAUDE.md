# CLAUDE.md — FamilyGuard

Read this first, then `HANDOVER.md` (full status, history, decisions, what's left).

## Who you work with
- The **product owner is non-technical**. Talk to them in **simple Egyptian Arabic**, no jargon. Code, comments and technical docs stay in English.
- Owner rules: make technical decisions yourself and explain them briefly. Ask only for approvals, money/accounts, or physical actions on a phone. Give click-by-click steps for anything they must do, and say how they'll know it worked. **Never claim a feature works until it has been tested** ("tested on a real phone" is a different claim from "automated tests pass"). No hidden surveillance, no Accessibility hacks, nothing that violates Google Play or App Store policy.
- Test device: Samsung Galaxy A56 (SM-A566B), Android 15/16, Standard Mode. **Never ask for a factory reset** (Protected/Device-Owner mode is coded but untested by owner decision).

## Product in one paragraph
Parental control. An **Android child app** (Kotlin/Compose) enforces rules on the phone: it blocks apps with a full-screen overlay, applies daily time limits, pauses the internet or the whole device, enforces a daily data quota, and filters websites through a DNS filter inside a local `VpnService`. It reports usage, data, battery, permissions and health. A **parent web dashboard** (React + Vite, PWA, Arabic RTL default + English) manages everything through a **NestJS + PostgreSQL API** that also serves the dashboard and the APK. Pairing is by QR code.

## Layout
```
apps/backend        NestJS API. SQL migrations in apps/backend/migrations (numbered, auto-applied on start)
apps/dashboard      React dashboard (src/pages, src/i18n/{ar,en}.json — keep keys identical; a test enforces it)
apps/child-android  Android app (single :app module; pure-Kotlin logic in policy/, vpn/Dns.kt, vpn/Packets.kt, vpn/WebFilter.kt, data/PairingLink.kt)
scripts/            PowerShell automation (common.ps1 = shared helpers)
docs/               architecture, platform/store study, TASKS.md tracker, owner guides in Arabic (docs/guides/*-AR.md)
release/            built APK, served by the API at /download/FamilyGuard-Child.apk
```

## Commands (Windows; toolchain lives in C:\FamilyGuardTools)
| Do | Run |
|---|---|
| First time on a new PC | `SETUP-New-PC.bat` (or `powershell -ExecutionPolicy Bypass -File scripts\setup-tools.ps1`) |
| Start everything | `START-FamilyGuard.bat` (`scripts\start.ps1 [-Rebuild] [-NoBrowser] [-CheckOnly]`). It restarts an older running server automatically. |
| Backend tests (Jest + real Postgres) | `RUN-TESTS.bat` / `scripts\test-backend.ps1` |
| Dashboard build + tests | `cd apps\dashboard; npm run build; npx vitest run` |
| Android unit tests + APK | `BUILD-APK.bat` / `scripts\build-apk.ps1` → `release\FamilyGuard-Child.apk` |
| Android ↔ live server contract test | start a server, then `scripts\test-device-contract.ps1 -Base http://localhost:8080` |
| Test a server without touching the owner's | `cd apps\backend; $env:PORT=8090; node dist\main.js` (same DB) |

Current test counts: backend 69, Android JVM 53 (incl. the live contract test, skipped without a server), dashboard 3. Keep them green and add tests with every feature.

## Gotchas (each of these cost time before)
- **Paths with spaces** (`Desktop\next web\...`) break `sdkmanager.bat` and are risky for PostgreSQL, which is why the tools are in `C:\FamilyGuardTools`. Pass SDK package names through `--package_file`: cmd.exe splits `platforms;android-35` at the semicolon.
- **PowerShell 5.1**: native tools write to stderr, so scripts use `$ErrorActionPreference='Continue'` and check `$LASTEXITCODE`. Start `pg_ctl` with `Start-Process`, not `&` with redirection, or it hangs.
- **Bash heredocs** in this environment sometimes break on quotes and **drop backslashes** (a double backslash becomes a single one). Write patch scripts to a file and run them; for a literal backslash in Python use `chr(92)`.
- **Router module** (`android/.../router/`): local only. The parent's phone talks to the router on the home Wi-Fi; the router password stays on the phone (Keystore). `RouterAdapters.all` lists supported routers. Add an adapter **only after testing it on a real unit**. Plan: `docs/03-router-module-plan.md`.
- **Android string resources**: escape `'` and `"` as `\'` and `\"`. In Arabic text, put a space after "و" before Latin words (`و YouTube`), or the bidi rendering garbles it.
- **versionCode** increases on every build (minutes since 2026-01-01). Samsung refuses same-version reinstalls.
- **Signing**: debug builds use the shared TEST key `apps/child-android/keys/team-debug.keystore` (password `android`), so any teammate's APK updates over the installed one. It is not a secret and **must never sign a Play release**.
- **The device token is a bearer secret** (`Device <id>.<secret>`, stored hashed). Pairing codes are single-use and live 15 minutes.
- **Tenant isolation**: every parent route goes through `AccessService.assert*Access`; another family's resources return **404**. Add e2e tests for every new parent route (see the "tenant isolation" tests).
- **Policy changes**: any change affecting the phone must call `PolicyService.bumpVersion` in the same transaction. The phone polls `/device/v1/policy` with an ETag every 20 s.
- **i18n**: the dashboard shows API error **codes** translated in `errors.*`. New backend error codes need AR + EN strings.
- **Google sign-in**: the server verifies Google ID tokens itself (`auth/google.service.ts`, JWKS). In the Android app it is native (Credential Manager via the `FamilyGuardApp.googleSignIn` bridge), because Google blocks its sign-in page inside WebViews. A Google sign-in with the email of an existing password account links it and **removes the password** (anti pre-hijacking).
- **The owner may have a server running on :8080** (their START window). Don't kill it silently. Use port 8090 for your own tests.
