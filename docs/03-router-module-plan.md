# FamilyGuard — Router Management Module: plan (Rev 1, 2026-12-04)

Status: **proposal, nothing implemented yet.**

> **Owner decision (2026-12-04): local mode first.** The parent manages the router only while at home,
> exactly like a Router Chef-style app: the FamilyGuard Android app (parent mode) talks **directly** to the
> router over the home Wi-Fi. No home agent, no server relay, no remote control for now. The router password
> stays on the parent's phone (Android Keystore). The web dashboard cannot do this (a browser page cannot
> log in to a LAN router), so this is a native screen in the app. The home-agent design below is kept for a
> possible later "manage from outside" phase.
Constraint that shapes everything: **a home router can only be administered from inside the home network.**
Our server (guard.nextechitsolutions.com) cannot reach `192.168.1.1` in the family's house, and we must
never ask a family to open their router's admin port to the internet.

---

## 1. Feature analysis (what the brief asks, what is realistic)

The brief is modelled on the Android app "Router Chef" (a single-device app that logs in to the router's
own web admin page over Wi-Fi with the owner's admin password). We build our own implementation. We do
not copy its code, name or look. Router Chef's internals were **not** inspected; the analysis below uses
the brief plus general knowledge of consumer-router firmware.

| Area | Feature | Realistic? | Notes |
|---|---|---|---|
| Connection | Detect router (gateway IP, model, firmware), login with admin password, status | ✅ | Fingerprint the login page / info endpoint per vendor |
| Wi-Fi | Read/change SSID, password, hidden, on/off, bands | ✅ most models | Changing SSID/password disconnects every device incl. the agent: needs a "reconnect" flow |
| Wi-Fi | TX power, max clients | ⚠️ model-dependent | Many ISP firmwares hide these |
| Speed | Per-device bandwidth limit (e.g. 6 Mbps) | ⚠️ model-dependent | TP-Link VR/Archer often have QoS/bandwidth control; ISP-branded Huawei often do not |
| Devices | List connected devices (name, MAC, IP, Wi-Fi/LAN, band) | ✅ | From DHCP/WLAN tables |
| Devices | Block / unblock a device | ✅ most models | MAC filter, ACL or the router's parental-control rule. Weakness: **MAC randomization** (Android 10+/iOS 14+ use a random MAC per network; the child can turn on "randomized MAC" again or change it) |
| Parental | Per-device schedules, weekdays/weekends, pause/resume | ⚠️ model-dependent | If the router has none, the agent can emulate schedules by block/unblock at the right times (agent must be online) |
| Usage | Per-device daily traffic, history, quota | ⚠️ rarely reliable | Most ISP routers expose only total WAN counters. We show only what the router really reports |
| DNS | Read/change DNS, family presets (Cloudflare Families 1.1.1.3, CleanBrowsing, AdGuard Family), restore auto | ✅ most models | Some ISP firmwares lock DNS. Clearly explain that DNS filtering is bypassable (VPN, DoH, mobile data) |
| DSL | Sync speeds, attainable speeds, SNR, attenuation, mode, uptime, WAN status | ✅ on DSL models | With plain-language Arabic explanations |
| ISP | WAN/PPPoE view and edit, saved profiles | ⚠️ risky | A wrong PPPoE change takes the house offline and the agent with it. Later phase, with a "restore last working profile" safeguard |
| Maintenance | Reboot, uptime, model/firmware, open the original admin page | ✅ | |
| Maintenance | Factory reset | ⚠️ last phase | Double confirmation; explains that the internet settings (PPPoE) must be re-entered |

## 2. Compatibility matrix (starting list; **every row is unverified until tested on a real unit**)

| Model in brief | Real vendor / type | Likely admin interface | Notes |
|---|---|---|---|
| DN8245V | Huawei, fibre ONT | Web UI (form + token) | Often ISP-locked admin account |
| DG8045 | Huawei, VDSL (WE Egypt) | Web UI with JSON API + CSRF | Common in Egypt |
| HG630 V2 | Huawei, VDSL (WE Egypt) | Web UI with JSON API + CSRF | Common in Egypt |
| HG633 | Huawei, VDSL | Web UI JSON | |
| HG531 V1 | Huawei, ADSL (old) | Legacy web forms | Older firmware, fewer features |
| H188A | **ZTE**, VDSL | Web UI (ZTE "Lua" pages) | Brief says "verify identity": it is ZTE |
| VN020-F3 | **TP-Link** (not Huawei), VDSL (WE Egypt) | TP-Link web API, encrypted login | Brief lists it under Huawei by mistake |
| VMG3625 | **Zyxel** (not Huawei), VDSL | Zyxel web API (encrypted) | Brief lists it under Huawei by mistake |
| TD-W9960 | TP-Link, VDSL | TP-Link "cgi" API, RSA/AES login | |
| TD-W8968 | TP-Link, ADSL (old) | Legacy cgi | |
| VR400 / VR600 / VR900 | TP-Link Archer VDSL | TP-Link API, RSA/AES login | Often has QoS + parental control |
| H168N / H108N | ZTE, VDSL / ADSL | ZTE web pages | |
| ND300 | TotoLink, ADSL | Web forms / cgi | |
| OpenWrt (any) | — | ubus JSON-RPC (documented) | The only fully documented API; good reference adapter |

Standard protocols: **TR-064** (rare on these models, common on AVM FRITZ!Box), **UPnP IGD** (read-only
WAN status and byte counters, no device control), **SNMP** (usually disabled). We use them only where a
router really has them. The main path is the router's **own web admin API**, logged in with the
**owner's own admin password**: no exploits, no default-password guessing, no security bypasses.

## 3. Architecture: a home agent

```
Parent dashboard (anywhere) ──HTTPS──> FamilyGuard API (VPS) <──HTTPS (outbound only)── Home agent ──LAN──> Router 192.168.1.1
                                       command queue + results                         (inside the house)
```

- **Home agent** = a new role in the existing FamilyGuard Android app ("Home hub"), running on an Android
  phone/tablet that stays at home on the Wi-Fi and on a charger (an old phone is ideal). It makes only
  outbound HTTPS connections to our server, so nothing is opened on the router.
  A Windows agent (always-on home PC) can follow with the same protocol.
- Why not the child's phone: it leaves the house, and the child could extract the router password from it.
  Why not the parent's phone: it is not at home when the parent is at work or abroad.
- **Router Adapter interface** (Kotlin, pure logic + HTTP), one implementation per vendor/firmware family:
  `probe() → RouterIdentity?`, `login()`, `capabilities()`, `info()`, `devices()`, `block(mac)`,
  `unblock(mac)`, `wifi()`, `setWifi()`, `dns()`, `setDns()`, `dsl()`, `reboot()`, … Every unsupported
  operation returns `Unsupported`, never a fake success.
- **Commands**: the server stores a command (`op`, non-secret params, who asked, confirmation), the agent
  long-polls, executes, and reports `succeeded / failed(code) / unsupported` plus a fresh read-back of the
  changed setting. The dashboard shows only that real result.
- **FamilyGuard integration**: the child's Android app reports its current Wi-Fi IP/SSID. The agent
  matches it with the router's DHCP table, which identifies the child's phone on the home network
  automatically (no MAC typing, and it survives MAC randomization because it is re-matched by IP).
  Router-level rules affect only the home network. Phone-level rules (VPN/app blocking) work everywhere.
  The UI labels the two clearly.

## 4. Security design

- Router admin and PPPoE passwords **stay on the home agent only**, encrypted with the Android Keystore
  (AES-GCM, hardware-backed key). The server never receives them. A server breach therefore cannot reveal
  router passwords, and no router credential goes to any third party.
- The agent is enrolled like a phone (one-time code / Google), with its own bearer token (hashed on the
  server) and is bound to one family. All existing tenant-isolation rules apply (another family's routers → 404).
- Roles: only family `owner`/`parent` members can issue router commands. Children never can.
- Sensitive operations (Wi-Fi password, PPPoE, DNS, reboot, factory reset) require a confirmation token
  from the dashboard. Factory reset needs two confirmations plus re-typing the router name.
- Every command and result is written to `audit_log` (who, what, when, outcome; never secrets).
- Change-safety: before changing Wi-Fi/PPPoE the agent saves the previous values locally and, if it cannot
  reach the server or router afterwards, reports what happened when it reconnects.

## 5. Database changes (migration 008+)

- `home_agents` (id, family_id, secret_hash, platform, model, app_version, status, last_seen_at)
- `routers` (id, family_id, agent_id, vendor, model, firmware, gateway_ip, capabilities jsonb, status, last_seen_at)
- `router_commands` (id, router_id, op, params jsonb (no secrets), status, result jsonb, error_code,
  requested_by, confirmed, created_at, started_at, finished_at)
- `network_devices` (id, router_id, mac, last_ip, hostname, custom_name, child_id, conn_type, band,
  blocked, first_seen_at, last_seen_at)
- `router_schedules` (id, router_id, child_id or device group, weekday mask, start/end minute, action)
- `router_line_samples` (router_id, sampled_at, dsl jsonb): history for the line-quality chart
- `device_groups` / `device_group_members` (later phase)

## 6. API changes

Parent (JWT, tenant-checked):
`GET/POST /v1/families/:id/routers` · `GET /v1/routers/:id` · `POST /v1/routers/:id/commands` →
`{commandId}` · `GET /v1/routers/:id/commands/:cid` · `GET /v1/routers/:id/devices` ·
`PATCH /v1/network-devices/:id` (name, child) · `GET/PUT /v1/routers/:id/schedules` ·
`POST /v1/families/:id/agent-pairing-codes`.

Agent (`Agent <id>.<secret>`):
`POST /agent/v1/enroll` · `GET /agent/v1/commands/next` (long-poll) · `POST /agent/v1/commands/:cid/result` ·
`PUT /agent/v1/routers/:rid/state` (identity, capabilities, devices, line stats) · heartbeat.

## 7. UI / UX

A new bottom-nav entry **"الراوتر / Router"**: overview card (online/offline, model, uptime, internet
status in plain words), then sections that appear **only if the router supports them**: Wi-Fi, Devices
(with "who is this?" assignment to children, block/unblock), Schedules, Usage, Speed, DNS & filtering,
Line info (DSL with simple Arabic explanations), ISP settings, Maintenance. Unsupported features are shown
once in a collapsed "Not available on this router" list, never as dead buttons. On each child's page, a
"Home Wi-Fi" panel shows their recognised devices and router rules next to the phone rules. Dark theme
is added for the whole dashboard at the same time.

## 8. Roadmap

| Phase | Scope | Needs a real router? |
|---|---|---|
| R0 | DB, agent role + enrollment, command queue, Router section UI with real states, router auto-detection (gateway IP + login-page fingerprint), Wi-Fi IP reporting from child app | No (end-to-end tested with an automated fake-router test server) |
| R1 | First adapter (owner's router): login, info, connected devices, reboot | **Yes** |
| R2 | Block/unblock device, assign devices to children, Wi-Fi name/password, DNS presets | Yes |
| R3 | Schedules (router-native or agent-emulated), DSL/line info + history | Yes |
| R4 | Speed limits, usage/quota (where real counters exist), ISP/PPPoE profiles, factory reset | Yes |
| R5 | More adapters (TP-Link family, ZTE, Zyxel, OpenWrt), Windows agent, dark theme polish | Per model |

## 9. Now vs. needs a router

**Can be built and tested now:** everything in R0, the adapter framework, the safety/confirmation flows,
the UI with honest "unsupported / needs agent / authentication required" states, and an OpenWrt adapter
(OpenWrt runs in a VM, and its API is documented).

**Needs the physical router:** every vendor adapter. Each must be built against, and tested on, a real unit
with the owner's admin password, because firmware versions differ. Each adapter ships only after a
real test: "works on DG8045 firmware X", never "supports Huawei".

## Open questions for the owner

1. Exact router model at home (sticker under the router) and the internet company (WE, Vodafone, Orange, Etisalat/e&).
2. Is there an Android phone/tablet (or a PC) that can stay at home, on Wi-Fi and on a charger, as the "home hub"?
3. Do you know the router's admin password (not the Wi-Fi password)?
