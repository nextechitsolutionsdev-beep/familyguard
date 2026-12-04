# Deploying FamilyGuard on a VPS with Dokploy

Target: one Docker container (API + dashboard + APK download) behind Dokploy's Traefik (automatic Let's Encrypt HTTPS), plus a Dokploy-managed PostgreSQL.

> Status: **deployed 2026-12-03 at https://guard.nextechitsolutions.com** (Dokploy, behind Cloudflare proxy). Verified from the dev PC over the internet: health/DB ok, dashboard served, APK download intact (sha256 match), live Android contract test passed against production (it created a throwaway `contract-…@familyguard.test` parent).
>
> Auto-deploy: Dokploy **Autodeploy** is on and a GitHub webhook (repo Settings → Webhooks, push event, `application/json`) points at the Dokploy webhook URL. Every push to `main` rebuilds and redeploys. The webhook URL is a secret: never commit it.
>
> Known follow-up: behind Cloudflare, `TRUST_PROXY=true` (1 hop) makes `req.ip` the Cloudflare edge IP, so the in-memory rate limit is shared per edge. Trust 2 hops (Cloudflare + Traefik) or read `CF-Connecting-IP` with Cloudflare IP allow-listing.

## 0. Prerequisites
- A DNS **A record** for the chosen (sub)domain → the VPS public IP, e.g. `guard.example.com`. Check it with `nslookup guard.example.com`.
- Ports 80 and 443 open on the VPS (Dokploy/Traefik needs them for the certificate).
- The code reachable by Dokploy: a **private GitHub repository** (recommended; Dokploy has a GitHub integration) or another Git provider.

## 1. Database
Dokploy → Project → **Create Service → Database → PostgreSQL**
- Name `familyguard-db`, database `familyguard`, user `familyguard`, password: let Dokploy generate it.
- Version 17.
- Do **not** expose it publicly (no external port).
- Deploy, then copy the **Internal Connection URL** (`postgresql://familyguard:…@familyguard-db…:5432/familyguard`).
- Turn on **Backups** in the database's Backups tab (daily, keep 7). They need an S3-compatible destination configured in Dokploy Settings → Destinations.

## 2. Application
Dokploy → same Project → **Create Service → Application**
- Source: the GitHub repo, branch `main`, build type **Dockerfile**, Dockerfile path `Dockerfile`, context `.`.
- **Environment**:
  ```
  DATABASE_URL=<internal connection URL from step 1>
  JWT_SECRET=<64 random characters; generate e.g. with: openssl rand -hex 32>
  PUBLIC_URL=https://guard.example.com
  ADMIN_EMAILS=<platform owner email(s), comma-separated: they can open the separate admin site at /admin (not linked from the parent dashboard, not shown in the app)>
  GOOGLE_CLIENT_ID=<optional: Google OAuth "Web application" client ID; enables "Continue with Google">
  DEVICE_OFFLINE_MINUTES=30
  DEVICE_LONG_OFFLINE_HOURS=24
  ```
  (`NODE_ENV`, `PORT=8080`, `TRUST_PROXY`, `DASHBOARD_DIR` and `DOWNLOADS_DIR` are already set in the image.)
- **Domains** → add `guard.example.com`, container port **8080**, HTTPS on, certificate **Let's Encrypt**.
- Deploy. Watch the build logs. Startup logs should show `Applied migration 001…005` and `Server ready on port 8080`.

## 3. Verify
- `https://guard.example.com/health` → `{"status":"ok","database":"ok",…}`
- `https://guard.example.com/v1/server-info` → `publicUrl` is the https address. Pairing QR codes now contain it, so phones link from anywhere.
- Open the dashboard, create the parent account, add a child, and pair a phone **on mobile data (Wi-Fi off)**.
- Run the live contract test against production from the dev PC (it creates a throwaway account): `scripts\test-device-contract.ps1 -Base https://guard.example.com`

## 4. Updating
Push to `main` → Dokploy redeploys (enable "Auto Deploy" or press Deploy). Migrations apply automatically on startup. After changing the Android app, rebuild the APK (`BUILD-APK.bat`) and commit `release/FamilyGuard-Child.apk`, so the server offers the new version.

## 5. Security checklist (production)
- [ ] Strong unique `JWT_SECRET`. The app refuses to start if it contains `change-me`.
- [ ] Database not exposed publicly; backups on and **tested by restoring once**.
- [ ] HTTPS only (Traefik redirect HTTP→HTTPS on the domain).
- [ ] Release Android build uses HTTPS only (`cleartext=false` in the release build type). Debug/test APKs still allow HTTP for the local Wi-Fi setup.
- [ ] Later: rate limiting moved to Redis if running more than one replica (the current limiter is in-memory).

## Google sign-in (parents)

1. Google Cloud console → a project → **Google Auth Platform**: app name FamilyGuard, External audience, support email.
2. **Clients → Create client → Web application**. Authorized JavaScript origins: `https://guard.nextechitsolutions.com` (add `http://localhost:8080` and `http://localhost` for local tests). No redirect URIs needed.
3. **Clients → Create client → Android**. Package `com.familyguard.child`, SHA-1 of the signing key. Team test key: `03:0D:16:E6:C7:44:0E:11:6B:CD:00:FB:A0:53:E4:FB:29:AE:6B:F9`. A Play release key needs its own Android client.
4. The **Web** client ID (not the Android one) is set in the `Dockerfile` (`ENV GOOGLE_CLIENT_ID=...`, Google Cloud project `familyguard-516615`). To use another one, set `GOOGLE_CLIENT_ID` in Dokploy → Environment, then Deploy. The app asks the server for it at runtime: no rebuild needed.

The client ID is public (it is sent to browsers); there is no client secret in this flow. While the consent screen is in "Testing", only listed test users can sign in. Publish it for everyone.
