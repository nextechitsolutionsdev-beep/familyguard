# FamilyGuard — Android vs iOS capability & store-compliance study

> Date: 2026-11-28 · Status: research (no iOS code yet) · Items marked *verify* must be confirmed with a prototype or the store's current policy text before launch.

## ملخص بالعربي (للمالك)

- **أندرويد** هو الأقوى للرقابة الأبوية. نقدر نحظر تطبيقات، ونحدد وقت كل تطبيق، ونقفل النت، ونحسب استهلاك الإنترنت، وكل ده من غير ما نعمل ضبط مصنع للموبايل (الوضع العادي). الحاجات اللي بتحتاج ضبط مصنع (الوضع المحمي) هي اللي بتمنع الطفل إنه يلغي البرنامج أو يمسحه.
- **آيفون** مختلف خالص. Apple مش بتسمح لأي تطبيق يتحكم في تطبيقات تانية غير عن طريق نظام "Screen Time" بتاعها. ده محتاج موافقة خاصة من Apple، ومحتاج كمان إن الطفل يبقى في "Family Sharing" مع الأب. على الآيفون نقدر نحظر تطبيقات ومواقع ونحدد أوقات. اللي **منقدرش** نعمله على آيفون: نعرف استهلاك الإنترنت لكل تطبيق، أو نحدد باقة نت يومية بدقة، أو نبعت تقارير الاستخدام التفصيلية للسيرفر.
- **عشان نبني تطبيق آيفون لازم يكون عندنا جهاز Mac** (أو خدمة Mac على الإنترنت) و**حساب Apple Developer بـ 99 دولار في السنة**. ده مش محتاجينه دلوقتي. هنحتاجه بعد ما نسخة أندرويد تنجح.
- **النشر على Google Play** محتاج حساب مطور (25 دولار مرة واحدة)، وتحقق من الهوية، وتجربة مغلقة مع 12 مُختبِر لمدة 14 يوم لو الحساب شخصي. وكمان محتاج نملأ نماذج بنشرح فيها ليه بنستخدم صلاحيات الـVPN والمراقبة.
- كل اللي بنبنيه **ماشي مع سياسات Google وApple**: لا تجسس مخفي، ولا Accessibility كحل أساسي، ولا ثغرات.

---

## 1. Capability comparison

| Capability | Android Standard (no reset) | Android Protected 🔒 (Device Owner) | iOS (Screen Time APIs) |
|---|---|---|---|
| Block specific apps | 🟡 block screen over the app | ✅ OS suspends the app | ✅ `ManagedSettings` shield (apps chosen via `FamilyActivityPicker`) |
| Daily time limit per app | 🟡 | ✅ | ✅ `DeviceActivity` thresholds → shield |
| Schedules (study / sleep) | 🟡 | ✅ | ✅ `DeviceActivity` schedules (work even when our app isn't running) |
| Pause the whole device | 🟡 | ✅ | ✅ shield all apps except allowed ones |
| Pause internet | 🟡 local VPN | ✅ locked VPN | 🟡 network content filter (`NEFilterDataProvider`, allowed with FamilyControls authorization — *verify*) or shield-all |
| Daily data quota (MB) | ✅ measure / 🟡 enforce | ✅ | ❌ no public per-app data-usage API |
| Website / domain filtering | 🟡 DNS in local VPN | ✅ | ✅ `ManagedSettings.webContent` + filter extension |
| Prevent app installs | ❌ (detect + auto-block until approved) | ✅ | ✅ `application.denyAppInstallation` (*verify*) |
| Prevent removal of our app | 🟡 | ✅ | ✅ `application.denyAppRemoval` |
| Installed-app list sent to parent | ✅ package names | ✅ | ❌ apps are **opaque tokens**; names are only visible inside Apple-rendered UI |
| Usage reports on parent dashboard | ✅ per-app minutes uploaded | ✅ | 🟡 rendered on-device by a `DeviceActivityReport` extension, which **cannot send data off the device**. Only coarse data our app computes itself can be synced. |
| Remote command latency | seconds (poll/WebSocket) | seconds | seconds–minutes (APNs push; background limits) |
| Setup requirement | Install APK/Play app + grant permissions | Factory reset + QR | Child in parent's **Family Sharing**, parent approves with Apple ID, iOS 16+ |
| Special approval | Play declarations (VPN, monitoring) | — | **Family Controls distribution entitlement** requested from Apple |

**Architecture consequence (already built into the design):** every device reports a **capabilities list** (e.g. `app_block`, `app_time_limit`, `data_quota`, `web_filter`), and the dashboard only shows controls the device supports. Apps are stored as `{platform, appRef}`: an Android package name, or later an iOS opaque token. That lets the same backend and dashboard serve iOS later with no rewrite.

## 2. iOS — what is needed later

1. **Apple Developer Program** ($99/year), enrolled as an organization (needs a D-U-N-S number) for a commercial brand.
2. **Family Controls entitlement** (`com.apple.developer.family-controls`). The development version is available to every developer. The **distribution** version needs Apple's approval via a request form, so we apply early.
3. **A Mac with Xcode**, or a cloud macOS build service (Xcode Cloud, GitHub Actions macOS, Codemagic). The current Windows PC **cannot build iOS apps**.
4. App extensions: `DeviceActivityMonitor` (schedules/limits), `ShieldConfiguration` (custom block screen, Arabic/English), `DeviceActivityReport` (on-device reports).
5. Prototype questions (*verify*): token portability between parent and child devices in the same family; reliability of APNs-driven policy changes; content-filter behaviour.

## 3. Google Play — launch checklist (Android)

| Requirement | What it means for us | Status |
|---|---|---|
| Developer account | $25 one-time; identity verification. An organization account needs a D-U-N-S number. **New personal accounts must run a closed test with ≥12 testers for 14 days** before production. | Later (owner action) |
| Android developer verification | Google is rolling out developer-identity verification for apps installed on certified Android devices, **including sideloaded APKs**, region by region from 2026. Local ADB installs for development are exempt. *Verify the timeline for Egypt and the Gulf.* | Track |
| App signing | Play App Signing (Google holds the app key, we hold an **upload key**). Debug-signed test APKs are used until then. | Planned |
| Target SDK | Play requires a recent `targetSdk` (yearly bump). Our test build targets API 35 and must be raised before submission. | Planned |
| Monitoring / stalkerware policy | Persistent notification, visible icon, no hiding, marketed only for parental use, declared as a monitoring tool | Built into design |
| VpnService declaration | Parental control is an accepted use. The VPN stays local and sends nothing to our servers; this must be disclosed. | Built into design |
| Usage access / overlay | Allowed with prominent disclosure | Built into design |
| Accessibility API | **Not used.** | ✅ |
| Foreground service declaration | Justify `specialUse` for continuous enforcement | Planned |
| Families policy | The child app runs on children's devices, so the Families rules apply: no ads, no non-certified SDKs, no unneeded data. | Built into design (no ads/analytics SDKs) |
| Data safety form + privacy policy URL | Must match what we really collect | Phase 5 |
| Account deletion | In-app **and** web account deletion for parents | Phase 5 (API designed) |
| Billing (subscriptions) | In-app digital subscriptions on Android must use **Google Play Billing** (some regional alternatives exist). The web dashboard can use a web payment provider. | Future |

## 4. Apple App Store — key guidelines (for later)

- Parental-control features must use the **Screen Time APIs**. MDM-based parental control is heavily restricted by the guidelines, so we do not use MDM on iOS.
- Privacy: a privacy nutrition label, a privacy policy, and data minimization. No third-party analytics or ads in kids' contexts.
- In-app account deletion is required.
- Subscriptions sold inside the iOS app use **Apple In-App Purchase**.
- Sign in with Apple is required only if we offer other third-party social logins.

## 5. Legal & children's privacy (needs a lawyer before public launch)

| Law | Applies when | Our measures |
|---|---|---|
| Egypt — Personal Data Protection Law No. 151/2020 | Egyptian users | Consent, data minimization, security; *verify* licensing/registration duties with a lawyer |
| COPPA (USA) | Any US child under 13 | Verifiable parental consent (the parent creates the account and consents), minimal data, deletion on request |
| GDPR / GDPR-K (EU) & UK Children's Code | EU/UK users | Lawful basis, DPIA, data-subject rights, high-privacy defaults |
| Gulf states (KSA PDPL, UAE PDPL) | Expat parents' markets | *verify* with a lawyer |

Documents to prepare (Phase 5, with legal review): Privacy Policy (Arabic + English), Terms of Service, child-facing explanation screen, Data Processing records, and a retention policy.

## 6. Decisions taken

1. Android first, Standard Mode is what we test now. Protected Mode code is included but not activated on the owner's phone (no factory reset).
2. No Accessibility, no hidden monitoring, no private APIs, no MDM on iOS.
3. The backend data model is platform-neutral (capabilities + `{platform, appRef}`), ready for an iOS child app.
4. No ads or third-party analytics SDKs in the child app (Families policy, privacy).
5. Billing is designed for later: a `plans` / `subscriptions` / `entitlements` layer with store-specific payment adapters.
