# FamilyGuard

Parental-control platform: an Android child app enforces rules that parents manage from a web dashboard, through a central API.

> **Owner guides (Arabic):** [Run it](docs/guides/INSTALL-AR.md) · [Test on a phone](docs/guides/TESTING-AR.md) · [Troubleshooting](docs/guides/TROUBLESHOOTING-AR.md) · [External accounts](docs/guides/ACCOUNTS-AR.md) · [Restart / uninstall / offline behaviour](docs/guides/RELIABILITY-AR.md)

## Quick start (Windows)

Double-click **`START-FamilyGuard.bat`**. On first run it creates `apps/backend/.env` with random secrets, initializes a local PostgreSQL cluster, builds what is missing, starts the API on port 8080, and opens the dashboard.

| Script | Purpose |
|---|---|
| `START-FamilyGuard.bat` | Start database, API, and dashboard (`scripts/start.ps1`; `-Rebuild` forces a rebuild) |
| `STOP-Database.bat` | Stop the local PostgreSQL |
| `RUN-TESTS.bat` | Backend unit and end-to-end tests (`scripts/test-backend.ps1`) |
| `scripts/build-apk.ps1` | Android unit tests and debug APK, written to `release/FamilyGuard-Child.apk` |
| `scripts/test-device-contract.ps1` | Runs the Android networking code against the running server (needs the server started) |

The toolchain lives in `C:\FamilyGuardTools` (JDK 21, Android SDK 35, Gradle 8.11.1, PostgreSQL 17.7, database data). Paths containing spaces break `sdkmanager.bat` and are risky for PostgreSQL, which is why the toolchain sits outside the project folder.

## Layout

```
apps/backend        NestJS API + PostgreSQL (SQL migrations in apps/backend/migrations)
apps/dashboard      Parent web dashboard (React + Vite, Arabic RTL / English, PWA)
apps/child-android  Child app (Kotlin, Jetpack Compose, minSdk 26)
docs/               Architecture, platform/store study, task tracker, owner guides
scripts/            Setup / start / test / build automation (PowerShell)
release/            Built artifacts (child APK), served by the API at /download/
```

## Architecture (short)

- **Device API** (`/device/v1/*`): enrollment with a one-time pairing code, then `Authorization: Device <id>.<secret>`. The device polls the policy every 20 s using an ETag (304 when unchanged), sends a heartbeat every 60 s, uploads usage every 5 min, and sends the app inventory when it changes.
- **Parent API** (`/v1/*`): JWT access tokens (15 min) with rotating refresh tokens and reuse detection. Every family resource goes through `AccessService`; resources belonging to another family return 404.
- **Policy**: rules are stored normalized and compiled into a versioned document (`PolicyService.compile`). The child app evaluates it locally with `PolicyEngine`, so rules keep working offline.
- **Enforcement (Standard Mode)**: UsageStats detects the foreground app and a full-screen overlay covers blocked apps. Internet pause and daily quota use a local blackhole `VpnService`, which excludes FamilyGuard and always-allowed apps. **Protected Mode** (Device Owner: package suspension, baseline restrictions) is implemented in `owner/Owner.kt` but **not yet tested on a device**.

Full design: [docs/01-phase1-architecture.md](docs/01-phase1-architecture.md) · Store and iOS study: [docs/02-platform-and-store-study.md](docs/02-platform-and-store-study.md) · Status: [docs/TASKS.md](docs/TASKS.md)

## Verified so far (2026-11-28)

- Backend: 42/42 tests (Jest + real PostgreSQL), covering auth, refresh-token rotation and reuse, tenant isolation, enrollment, policy versioning and ETag, controls, usage reports, alerts, offline detection, and device retirement.
- Android: 16/16 JVM tests (policy engine, usage math). `ServerContractTest` passes against the live server.
- Dashboard: build passes; translation parity tests pass (3/3). Register, add child, pairing, pause internet, and block an app were checked in a browser against a simulated device.
- **Not yet verified on a real phone**: overlay blocking, VPN pause, quota, usage collection, and boot restart. See `docs/guides/TESTING-AR.md`.
