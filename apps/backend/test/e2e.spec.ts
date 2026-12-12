/**
 * End-to-end tests against a real PostgreSQL database.
 * Requires TEST_DATABASE_URL (the test runner script sets it). The schema is wiped first.
 */
import 'reflect-metadata';
import { NestExpressApplication } from '@nestjs/platform-express';
import { createServer, Server } from 'node:http';
import { AddressInfo } from 'node:net';
import { exportJWK, generateKeyPair, KeyLike, SignJWT } from 'jose';
import { Pool } from 'pg';
import request from 'supertest';
import { createApp } from '../src/bootstrap';
import { loadConfig } from '../src/config/config';
import { NotificationsService } from '../src/notifications/notifications.service';

const DB = process.env.TEST_DATABASE_URL;
const describeDb = DB ? describe : describe.skip;

describeDb('FamilyGuard API (e2e)', () => {
  let app: NestExpressApplication;
  let http: any;
  let pool: Pool;

  const parentA = { email: 'parent.a@example.com', password: 'Sup3rSecret!', displayName: 'Parent A', locale: 'ar' };
  const parentB = { email: 'parent.b@example.com', password: 'An0therSecret!', displayName: 'Parent B', locale: 'en' };
  let tokenA = '';
  let refreshA = '';
  let tokenB = '';
  let familyA = '';
  let childId = '';
  let deviceToken = '';
  let deviceId = '';

  const authA = () => ({ Authorization: `Bearer ${tokenA}` });
  const authB = () => ({ Authorization: `Bearer ${tokenB}` });
  const dev = () => ({ Authorization: `Device ${deviceToken}` });

  // A fake "Google": our own RSA key, published as a JWKS on a local port.
  const GOOGLE_CLIENT = 'test-client.apps.googleusercontent.com';
  let googleKey: KeyLike;
  let jwksServer: Server;
  const googleToken = async (claims: Record<string, unknown>, opts: { aud?: string; key?: KeyLike } = {}) =>
    new SignJWT({ email_verified: true, ...claims })
      .setProtectedHeader({ alg: 'RS256', kid: 'k1' })
      .setIssuer('https://accounts.google.com')
      .setAudience(opts.aud ?? GOOGLE_CLIENT)
      .setIssuedAt()
      .setExpirationTime('5m')
      .sign(opts.key ?? googleKey);

  beforeAll(async () => {
    const pair = await generateKeyPair('RS256');
    googleKey = pair.privateKey;
    const jwk = { ...(await exportJWK(pair.publicKey)), kid: 'k1', alg: 'RS256', use: 'sig' };
    jwksServer = createServer((_req, res) => {
      res.setHeader('Content-Type', 'application/json');
      res.end(JSON.stringify({ keys: [jwk] }));
    });
    await new Promise<void>((r) => jwksServer.listen(0, '127.0.0.1', r));
    const jwksUrl = `http://127.0.0.1:${(jwksServer.address() as AddressInfo).port}/certs`;
    pool = new Pool({ connectionString: DB });
    await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
    const config = loadConfig(
      { ...process.env, NODE_ENV: 'test', DATABASE_URL: DB!, JWT_SECRET: 'test-secret-that-is-long-enough-1234567890', DISABLE_JOBS: 'true', DEVICE_OFFLINE_MINUTES: '30', GOOGLE_CLIENT_ID: GOOGLE_CLIENT, GOOGLE_JWKS_URL: jwksUrl, ADMIN_EMAILS: ' Parent.A@Example.com ' },
      '/nonexistent/.env',
    );
    app = await createApp(config, { logger: false });
    await app.init();
    http = app.getHttpServer();
  });

  afterAll(async () => {
    await app?.close();
    await pool?.end();
    jwksServer?.close();
  });

  it('health check reports the database', async () => {
    const res = await request(http).get('/health').expect(200);
    expect(res.body).toMatchObject({ status: 'ok', database: 'ok' });
  });

  describe('authentication', () => {
    it('registers a parent and creates their family', async () => {
      const res = await request(http).post('/v1/auth/register').send(parentA).expect(201);
      expect(res.body.accessToken).toBeTruthy();
      tokenA = res.body.accessToken;
      refreshA = res.body.refreshToken;
      const me = await request(http).get('/v1/me').set(authA()).expect(200);
      expect(me.body).toMatchObject({ email: parentA.email, locale: 'ar' });
      expect(me.body.families).toHaveLength(1);
      expect(me.body.families[0].role).toBe('owner');
      familyA = me.body.families[0].id;
    });

    it('rejects a duplicate email (case-insensitive)', async () => {
      const res = await request(http).post('/v1/auth/register').send({ ...parentA, email: 'PARENT.A@example.com' }).expect(409);
      expect(res.body.error.code).toBe('EMAIL_TAKEN');
    });

    it('rejects invalid input with VALIDATION_ERROR', async () => {
      const res = await request(http).post('/v1/auth/register').send({ email: 'bad', password: '1' }).expect(400);
      expect(res.body.error.code).toBe('VALIDATION_ERROR');
    });

    it('rejects a wrong password', async () => {
      const res = await request(http).post('/v1/auth/login').send({ email: parentA.email, password: 'nope' }).expect(401);
      expect(res.body.error.code).toBe('INVALID_CREDENTIALS');
    });

    it('logs in with the right password', async () => {
      const res = await request(http).post('/v1/auth/login').send({ email: parentA.email, password: parentA.password }).expect(200);
      expect(res.body.accessToken).toBeTruthy();
    });

    it('rotates refresh tokens and detects reuse', async () => {
      const first = await request(http).post('/v1/auth/refresh').send({ refreshToken: refreshA }).expect(200);
      expect(first.body.refreshToken).not.toEqual(refreshA);
      // Re-using the old token revokes every session, including the new one.
      await request(http).post('/v1/auth/refresh').send({ refreshToken: refreshA }).expect(401);
      await request(http).post('/v1/auth/refresh').send({ refreshToken: first.body.refreshToken }).expect(401);
    });

    it('rejects requests without a token', async () => {
      const res = await request(http).get('/v1/me').expect(401);
      expect(res.body.error.code).toBe('UNAUTHORIZED');
    });
  });

  describe('Google sign-in', () => {
    it('tells the dashboard which Google client to use', async () => {
      const res = await request(http).get('/v1/auth/options').expect(200);
      expect(res.body).toEqual({ google: { clientId: GOOGLE_CLIENT } });
    });

    it('creates a parent with a family on first Google sign-in, then signs the same person in again', async () => {
      const credential = await googleToken({ sub: 'g-111', email: 'mona@gmail.com', name: 'Mona' });
      const first = await request(http).post('/v1/auth/google').send({ credential, locale: 'en' }).expect(200);
      expect(first.body.created).toBe(true);
      const me = await request(http).get('/v1/me').set({ Authorization: `Bearer ${first.body.accessToken}` }).expect(200);
      expect(me.body).toMatchObject({ email: 'mona@gmail.com', displayName: 'Mona', locale: 'en' });
      expect(me.body.families[0].role).toBe('owner');
      const again = await request(http).post('/v1/auth/google').send({ credential: await googleToken({ sub: 'g-111', email: 'mona@gmail.com' }) }).expect(200);
      expect(again.body.created).toBe(false);
      const me2 = await request(http).get('/v1/me').set({ Authorization: `Bearer ${again.body.accessToken}` }).expect(200);
      expect(me2.body.id).toBe(me.body.id);
      // A Google-only account has no password to guess.
      await request(http).post('/v1/auth/login').send({ email: 'mona@gmail.com', password: 'anything-at-all' }).expect(401);
    });

    it('rejects tokens for another app, from another signer, or without a verified email', async () => {
      const other = await request(http).post('/v1/auth/google').send({ credential: await googleToken({ sub: 'g-2', email: 'x@gmail.com' }, { aud: 'someone-else' }) }).expect(401);
      expect(other.body.error.code).toBe('GOOGLE_TOKEN_INVALID');
      const forgedKey = (await generateKeyPair('RS256')).privateKey;
      const forged = await request(http).post('/v1/auth/google').send({ credential: await googleToken({ sub: 'g-2', email: 'x@gmail.com' }, { key: forgedKey }) }).expect(401);
      expect(forged.body.error.code).toBe('GOOGLE_TOKEN_INVALID');
      const unverified = await request(http).post('/v1/auth/google').send({ credential: await googleToken({ sub: 'g-2', email: 'x@gmail.com', email_verified: false }) }).expect(401);
      expect(unverified.body.error.code).toBe('GOOGLE_EMAIL_UNVERIFIED');
    });

    it('links an existing password account with the same email and cuts off the old password and sessions', async () => {
      const reg = await request(http).post('/v1/auth/register').send({ email: 'Link.Me@gmail.com', password: 'Typed-By-Someone1', displayName: 'Old', locale: 'ar' }).expect(201);
      const res = await request(http).post('/v1/auth/google').send({ credential: await googleToken({ sub: 'g-333', email: 'link.me@gmail.com', name: 'Real Owner' }) }).expect(200);
      expect(res.body.created).toBe(false);
      await request(http).post('/v1/auth/login').send({ email: 'link.me@gmail.com', password: 'Typed-By-Someone1' }).expect(401);
      await request(http).post('/v1/auth/refresh').send({ refreshToken: reg.body.refreshToken }).expect(401);
      const me = await request(http).get('/v1/me').set({ Authorization: `Bearer ${res.body.accessToken}` }).expect(200);
      expect(me.body.email).toBe('Link.Me@gmail.com');
      // A second, different Google account cannot take over the same email.
      const clash = await request(http).post('/v1/auth/google').send({ credential: await googleToken({ sub: 'g-999', email: 'link.me@gmail.com' }) }).expect(409);
      expect(clash.body.error.code).toBe('EMAIL_TAKEN');
    });
  });

  describe('children', () => {
    it('requires guardian consent to add a child', async () => {
      await request(http).post(`/v1/families/${familyA}/children`).set(authA()).send({ name: 'Omar' }).expect(400);
    });

    it('rejects an unknown time zone', async () => {
      await request(http)
        .post(`/v1/families/${familyA}/children`)
        .set(authA())
        .send({ name: 'Omar', timezone: 'Mars/Olympus', consent: { accepted: true, version: 'v1' } })
        .expect(400);
    });

    it('creates a child profile', async () => {
      const res = await request(http)
        .post(`/v1/families/${familyA}/children`)
        .set(authA())
        .send({ name: 'Omar', birthYear: 2014, timezone: 'Africa/Cairo', consent: { accepted: true, version: 'v1' } })
        .expect(201);
      expect(res.body).toMatchObject({ name: 'Omar', timezone: 'Africa/Cairo', deviceCount: 0 });
      childId = res.body.id;
      const list = await request(http).get(`/v1/families/${familyA}/children`).set(authA()).expect(200);
      expect(list.body).toHaveLength(1);
    });
  });

  describe('tenant isolation', () => {
    it("another parent cannot see or change this family's data", async () => {
      const reg = await request(http).post('/v1/auth/register').send(parentB).expect(201);
      tokenB = reg.body.accessToken;
      await request(http).get(`/v1/families/${familyA}/children`).set(authB()).expect(404);
      await request(http).get(`/v1/children/${childId}`).set(authB()).expect(404);
      await request(http).post(`/v1/children/${childId}/internet/pause`).set(authB()).send({}).expect(404);
      await request(http).post(`/v1/children/${childId}/pairing-codes`).set(authB()).expect(404);
      await request(http).put(`/v1/children/${childId}/apps/com.zhiliaoapp.musically/rule`).set(authB()).send({ action: 'block' }).expect(404);
      await request(http).get(`/v1/children/${childId}/usage`).set(authB()).expect(404);
    });
  });

  describe('device enrollment and sync', () => {
    let code = '';

    it('creates a pairing code', async () => {
      const res = await request(http).post(`/v1/children/${childId}/pairing-codes`).set(authA()).expect(201);
      expect(res.body.code).toMatch(/^[A-Z2-9]{8}$/);
      code = res.body.code;
    });

    it('rejects a wrong pairing code', async () => {
      const res = await request(http).post('/device/v1/enroll').send({ pairingCode: 'AAAAAAAA', device: {} }).expect(400);
      expect(res.body.error.code).toBe('INVALID_PAIRING_CODE');
    });

    it('enrolls a phone with the code (typed with a dash, lowercase)', async () => {
      const typed = `${code.slice(0, 4)}-${code.slice(4)}`.toLowerCase();
      const res = await request(http)
        .post('/device/v1/enroll')
        .send({ pairingCode: typed, device: { model: 'Pixel 7', manufacturer: 'Google', osVersion: '14', sdkInt: 34, appVersion: '0.1.0' }, capabilities: ['app_block'] })
        .expect(201);
      expect(res.body.child).toEqual({ id: childId, name: 'Omar' });
      deviceToken = res.body.deviceToken;
      deviceId = res.body.deviceId;
    });

    it('a pairing code works only once', async () => {
      await request(http).post('/device/v1/enroll').send({ pairingCode: code, device: {} }).expect(400);
    });

    it('rejects a forged device token', async () => {
      await request(http).get('/device/v1/policy').set({ Authorization: `Device ${deviceId}.forged` }).expect(401);
      await request(http).get('/device/v1/policy').set({ Authorization: 'Device garbage' }).expect(401);
    });

    it('device gets the initial policy, then 304 with the same ETag', async () => {
      const res = await request(http).get('/device/v1/policy').set(dev()).expect(200);
      expect(res.body).toMatchObject({ schemaVersion: 1, childId, internet: { paused: false }, device: { paused: false }, apps: [] });
      const etag = res.headers.etag;
      await request(http).get('/device/v1/policy').set({ ...dev(), 'If-None-Match': etag }).expect(304);
    });

    it('heartbeat records state and the parent sees the device online', async () => {
      const policy = await request(http).get(`/v1/children/${childId}/policy`).set(authA()).expect(200);
      const hb = await request(http)
        .post('/device/v1/heartbeat')
        .set(dev())
        .send({ policyVersion: policy.body.version, permissions: { usageAccess: true, overlay: true, vpn: true, notifications: true }, vpnActive: true })
        .expect(200);
      expect(hb.body.policyVersion).toBe(policy.body.version);
      const devices = await request(http).get(`/v1/children/${childId}/devices`).set(authA()).expect(200);
      expect(devices.body[0]).toMatchObject({ model: 'Pixel 7', online: true, policyUpToDate: true, vpnActive: true });
    });

    it('notifies the parent when a permission is revoked', async () => {
      await request(http).post('/device/v1/heartbeat').set(dev()).send({ permissions: { usageAccess: false, overlay: true } }).expect(200);
      const n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      const types = n.body.items.map((i: any) => i.type);
      expect(types).toContain('permission_lost');
      expect(types).toContain('device_enrolled');
      const lost = n.body.items.find((i: any) => i.type === 'permission_lost');
      expect(lost.payload.permission).toBe('usageAccess');
      // Parent B sees nothing of family A.
      const nb = await request(http).get('/v1/notifications').set(authB()).expect(200);
      expect(nb.body.items).toHaveLength(0);
    });

    it('uploads the app inventory and reports newly installed apps afterwards', async () => {
      await request(http)
        .put('/device/v1/apps')
        .set(dev())
        .send({ apps: [{ packageName: 'com.whatsapp', label: 'WhatsApp' }, { packageName: 'com.android.chrome', label: 'Chrome' }] })
        .expect(200);
      const second = await request(http)
        .put('/device/v1/apps')
        .set(dev())
        .send({ apps: [{ packageName: 'com.whatsapp', label: 'WhatsApp' }, { packageName: 'com.android.chrome', label: 'Chrome' }, { packageName: 'com.zhiliaoapp.musically', label: 'TikTok' }] })
        .expect(200);
      expect(second.body.newApps).toBe(1);
      const apps = await request(http).get(`/v1/children/${childId}/apps`).set(authA()).expect(200);
      expect(apps.body.map((a: any) => a.packageName).sort()).toEqual(['com.android.chrome', 'com.whatsapp', 'com.zhiliaoapp.musically']);
    });
  });

  describe('app icons and kinds', () => {
    const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64');
    const hash = require('node:crypto').createHash('sha256').update(PNG).digest('hex');

    it('asks only for missing icons, stores verified PNGs, serves them', async () => {
      const inv = await request(http)
        .put('/device/v1/apps')
        .set(dev())
        .send({
          apps: [
            { packageName: 'com.whatsapp', label: 'WhatsApp', kind: 'important', iconHash: hash },
            { packageName: 'com.android.chrome', label: 'Chrome', isSystem: true, kind: 'important' },
            { packageName: 'com.zhiliaoapp.musically', label: 'TikTok', kind: 'important' },
            { packageName: 'com.sec.android.app.clockpackage', label: 'Clock', isSystem: true, kind: 'system' },
            { packageName: 'com.sec.android.app.launcher', label: 'One UI Home', isSystem: true, kind: 'essential' },
          ],
        })
        .expect(200);
      expect(inv.body.missingIcons).toEqual([hash]);
      // A wrong hash (or non-PNG data) is silently refused.
      const bad = await request(http).put('/device/v1/icons').set(dev()).send({ icons: [{ hash: 'a'.repeat(64), png: PNG.toString('base64') }] }).expect(200);
      expect(bad.body.stored).toBe(0);
      const ok = await request(http).put('/device/v1/icons').set(dev()).send({ icons: [{ hash, png: PNG.toString('base64') }] }).expect(200);
      expect(ok.body.stored).toBe(1);
      const again = await request(http).put('/device/v1/apps').set(dev()).send({ apps: [{ packageName: 'com.whatsapp', label: 'WhatsApp', iconHash: hash }] }).expect(200);
      expect(again.body.missingIcons).toEqual([]);
      const img = await request(http).get(`/v1/icons/${hash}`).expect(200);
      expect(img.headers['content-type']).toBe('image/png');
      expect(Buffer.compare(img.body, PNG)).toBe(0);
      await request(http).get(`/v1/icons/${'b'.repeat(64)}`).expect(404);
    });

    it('hides essential apps from the parent and labels system tools', async () => {
      await request(http)
        .put('/device/v1/apps')
        .set(dev())
        .send({
          apps: [
            { packageName: 'com.whatsapp', label: 'WhatsApp', kind: 'important', iconHash: hash },
            { packageName: 'com.android.chrome', label: 'Chrome', isSystem: true, kind: 'important' },
            { packageName: 'com.zhiliaoapp.musically', label: 'TikTok', kind: 'important' },
            { packageName: 'com.sec.android.app.clockpackage', label: 'Clock', isSystem: true, kind: 'system' },
            { packageName: 'com.sec.android.app.launcher', label: 'One UI Home', isSystem: true, kind: 'essential' },
            { packageName: 'com.android.settings', label: 'Settings', isSystem: true, kind: 'important' },
          ],
        })
        .expect(200);
      const apps = await request(http).get(`/v1/children/${childId}/apps`).set(authA()).expect(200);
      const byPkg = Object.fromEntries(apps.body.map((a: any) => [a.packageName, a]));
      expect(byPkg['com.sec.android.app.launcher']).toBeUndefined();
      expect(byPkg['com.android.settings']).toBeUndefined(); // protected list, even if a phone calls it important
      expect(byPkg['com.sec.android.app.clockpackage'].kind).toBe('system');
      expect(byPkg['com.whatsapp']).toMatchObject({ kind: 'important', iconHash: hash });
    });
  });

  describe('website filtering', () => {
    it('normalizes what parents type into a domain', () => {
      const { normalizeDomain } = require('../src/web/web.controller');
      expect(normalizeDomain('https://www.Example.com/page?x=1')).toBe('example.com');
      expect(normalizeDomain('m.facebook.com')).toBe('m.facebook.com');
      expect(normalizeDomain('example.com:8080/x')).toBe('example.com');
      expect(normalizeDomain('مثال.مصر')).toMatch(/^xn--/);
      expect(normalizeDomain('not a site')).toBeNull();
      expect(normalizeDomain('localhost')).toBeNull();
      expect(normalizeDomain('192.168.1.1')).toBeNull();
    });

    it('turns on filters, adds rules, and the device policy carries them', async () => {
      await request(http).put(`/v1/children/${childId}/web/settings`).set(authA()).send({ adultFilter: true, safeSearch: true }).expect(200);
      const add = await request(http).post(`/v1/children/${childId}/web/rules`).set(authA()).send({ domain: 'https://www.Bad-Site.com/x', action: 'block' }).expect(201);
      expect(add.body).toEqual({ domain: 'bad-site.com', action: 'block' });
      await request(http).post(`/v1/children/${childId}/web/rules`).set(authA()).send({ domain: 'wikipedia.org', action: 'allow' }).expect(201);
      const bad = await request(http).post(`/v1/children/${childId}/web/rules`).set(authA()).send({ domain: 'nonsense', action: 'block' }).expect(400);
      expect(bad.body.error.code).toBe('INVALID_DOMAIN');
      const p = await request(http).get('/device/v1/policy').set(dev()).expect(200);
      expect(p.body.web).toEqual({ adultFilter: true, safeSearch: true, blockedDomains: ['bad-site.com'], allowedDomains: ['wikipedia.org'] });
    });

    it('records blocked attempts and shows them to the parent; other families see nothing', async () => {
      const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Cairo' }).format(new Date());
      await request(http)
        .post('/device/v1/usage')
        .set(dev())
        .send({ days: [{ localDate: today, apps: [], web: [{ domain: 'bad-site.com', count: 4 }, { domain: 'adult.example', count: 2 }] }] })
        .expect(200);
      const web = await request(http).get(`/v1/children/${childId}/web`).set(authA()).expect(200);
      expect(web.body.blockedToday).toEqual([{ domain: 'bad-site.com', count: 4 }, { domain: 'adult.example', count: 2 }]);
      expect(web.body.rules).toHaveLength(2);
      await request(http).get(`/v1/children/${childId}/web`).set(authB()).expect(404);
      await request(http).post(`/v1/children/${childId}/web/rules`).set(authB()).send({ domain: 'x.com', action: 'block' }).expect(404);
    });

    it('groups sub-addresses under the site and alerts the parent once per new site', async () => {
      const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Cairo' }).format(new Date());
      const send = (web: { domain: string; count: number }[]) =>
        request(http).post('/device/v1/usage').set(dev()).send({ days: [{ localDate: today, apps: [], web }] }).expect(200);
      await send([{ domain: 'pornsite.com', count: 1 }, { domain: 'thumbs.pornsite-cdn.com', count: 1 }, { domain: 'img.pornsite-cdn.com', count: 2 }]);
      let n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      expect(n.body.items[0]).toMatchObject({ type: 'web_blocked' });
      expect(n.body.items[0].payload.sites.sort()).toEqual(['pornsite-cdn.com', 'pornsite.com']);
      // Same sites again (higher counts) -> no new alert.
      await send([{ domain: 'pornsite.com', count: 3 }, { domain: 'thumbs.pornsite-cdn.com', count: 1 }, { domain: 'img.pornsite-cdn.com', count: 2 }]);
      // A new address of an already-alerted site -> still no new alert.
      await send([{ domain: 'video.pornsite-cdn.com', count: 1 }]);
      n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      expect(n.body.items.filter((i: any) => i.type === 'web_blocked' && i.payload.sites.includes('pornsite.com'))).toHaveLength(1);
      const web = await request(http).get(`/v1/children/${childId}/web`).set(authA()).expect(200);
      expect(web.body.blockedToday).toContainEqual({ domain: 'pornsite-cdn.com', count: 4 });
      expect(web.body.blockedToday).toContainEqual({ domain: 'pornsite.com', count: 3 });
      const { baseDomain } = require('../src/web/web.controller');
      expect(baseDomain('www.google.com.eg')).toBe('google.com.eg');
      expect(baseDomain('a.b.example.co.uk')).toBe('example.co.uk');
    });

    it('removes a rule', async () => {
      await request(http).delete(`/v1/children/${childId}/web/rules/bad-site.com`).set(authA()).expect(204);
      const p = await request(http).get('/device/v1/policy').set(dev()).expect(200);
      expect(p.body.web.blockedDomains).toEqual([]);
    });
  });

  describe('linking a phone with the child Google account', () => {
    let kidId = '';
    const devInfo = { device: { model: 'Pixel', manufacturer: 'Google', sdkInt: 35, appVersion: '0.5.0' }, capabilities: ['app_block'] };

    it('the parent saves the child Gmail (normalized); another family cannot reuse it', async () => {
      const res = await request(http)
        .post(`/v1/families/${familyA}/children`)
        .set(authA())
        .send({ name: 'Omar', googleEmail: ' Omar.Kid@Gmail.com ', consent: { accepted: true, version: '2026-11-v1' } })
        .expect(201);
      expect(res.body.googleEmail).toBe('omar.kid@gmail.com');
      kidId = res.body.id;
      const meB = await request(http).get('/v1/me').set(authB()).expect(200);
      const clash = await request(http)
        .post(`/v1/families/${meB.body.families[0].id}/children`)
        .set(authB())
        .send({ name: 'X', googleEmail: 'omar.kid@gmail.com', consent: { accepted: true, version: '2026-11-v1' } })
        .expect(409);
      expect(clash.body.error.code).toBe('CHILD_EMAIL_TAKEN');
    });

    it('the child signs in with that Google account and the phone is linked to the right child', async () => {
      const credential = await googleToken({ sub: 'kid-1', email: 'omar.kid@gmail.com' });
      const res = await request(http).post('/device/v1/enroll/google').send({ credential, ...devInfo }).expect(201);
      expect(res.body.child).toEqual({ id: kidId, name: 'Omar' });
      await request(http).get('/device/v1/policy').set({ Authorization: `Device ${res.body.deviceToken}` }).expect(200);
      const devices = await request(http).get(`/v1/children/${kidId}/devices`).set(authA()).expect(200);
      expect(devices.body).toHaveLength(1);
    });

    it('an unknown or forged Google account links nothing', async () => {
      const unknown = await request(http).post('/device/v1/enroll/google').send({ credential: await googleToken({ sub: 'x', email: 'stranger@gmail.com' }), ...devInfo }).expect(404);
      expect(unknown.body.error.code).toBe('CHILD_EMAIL_NOT_FOUND');
      const forged = await request(http)
        .post('/device/v1/enroll/google')
        .send({ credential: await googleToken({ sub: 'kid-1', email: 'omar.kid@gmail.com' }, { key: (await generateKeyPair('RS256')).privateKey }), ...devInfo })
        .expect(401);
      expect(forged.body.error.code).toBe('GOOGLE_TOKEN_INVALID');
    });

    it('after the parent removes the Gmail (or the child), it no longer links', async () => {
      await request(http).patch(`/v1/children/${kidId}`).set(authA()).send({ googleEmail: null }).expect(200);
      await request(http).post('/device/v1/enroll/google').send({ credential: await googleToken({ sub: 'kid-1', email: 'omar.kid@gmail.com' }), ...devInfo }).expect(404);
      await request(http).delete(`/v1/children/${kidId}`).set(authA()).expect(204);
    });
  });

  describe('parent controls change the device policy', () => {
    let version = 0;

    it('blocking an app bumps the version and appears in the policy', async () => {
      version = (await request(http).get('/device/v1/policy').set(dev()).expect(200)).body.version;
      await request(http).put(`/v1/children/${childId}/apps/com.zhiliaoapp.musically/rule`).set(authA()).send({ action: 'block' }).expect(200);
      const p = await request(http).get('/device/v1/policy').set({ ...dev(), 'If-None-Match': `"v${version}"` }).expect(200);
      expect(p.body.version).toBe(version + 1);
      expect(p.body.apps).toContainEqual({ packageName: 'com.zhiliaoapp.musically', action: 'block', dailyLimitMinutes: null });
    });

    it('sets a daily time limit and an always-allowed app', async () => {
      await request(http).put(`/v1/children/${childId}/apps/com.android.chrome/rule`).set(authA()).send({ action: 'limit', dailyLimitMinutes: 60 }).expect(200);
      await request(http).put(`/v1/children/${childId}/apps/com.whatsapp/rule`).set(authA()).send({ action: 'always_allow' }).expect(200);
      const p = await request(http).get('/device/v1/policy').set(dev()).expect(200);
      expect(p.body.apps).toContainEqual({ packageName: 'com.android.chrome', action: 'limit', dailyLimitMinutes: 60 });
      expect(p.body.apps).toContainEqual({ packageName: 'com.whatsapp', action: 'always_allow', dailyLimitMinutes: null });
    });

    it('a limit without minutes is rejected; phone apps cannot be blocked', async () => {
      await request(http).put(`/v1/children/${childId}/apps/com.android.chrome/rule`).set(authA()).send({ action: 'limit' }).expect(400);
      const res = await request(http).put(`/v1/children/${childId}/apps/com.android.phone/rule`).set(authA()).send({ action: 'block' }).expect(400);
      expect(res.body.error.code).toBe('APP_PROTECTED');
    });

    it('setting an app back to allow removes the rule', async () => {
      await request(http).put(`/v1/children/${childId}/apps/com.android.chrome/rule`).set(authA()).send({ action: 'allow' }).expect(200);
      const p = await request(http).get('/device/v1/policy').set(dev()).expect(200);
      expect(p.body.apps.find((a: any) => a.packageName === 'com.android.chrome')).toBeUndefined();
    });

    it('pauses the internet for 30 minutes, then resumes', async () => {
      const paused = await request(http).post(`/v1/children/${childId}/internet/pause`).set(authA()).send({ minutes: 30 }).expect(201);
      expect(paused.body.internet.paused).toBe(true);
      const until = new Date(paused.body.internet.pausedUntil).getTime();
      expect(until - Date.now()).toBeGreaterThan(29 * 60_000);
      expect(until - Date.now()).toBeLessThan(31 * 60_000);
      const p = await request(http).get('/device/v1/policy').set(dev()).expect(200);
      expect(p.body.internet.paused).toBe(true);
      const resumed = await request(http).delete(`/v1/children/${childId}/internet/pause`).set(authA()).expect(200);
      expect(resumed.body.internet).toMatchObject({ paused: false, pausedUntil: null });
    });

    it('pauses the device indefinitely and sets a 1 GB daily quota', async () => {
      await request(http).post(`/v1/children/${childId}/device/pause`).set(authA()).send({}).expect(201);
      await request(http).put(`/v1/children/${childId}/internet/quota`).set(authA()).send({ dailyQuotaMb: 1024 }).expect(200);
      const p = await request(http).get('/device/v1/policy').set(dev()).expect(200);
      expect(p.body.device).toEqual({ paused: true, pausedUntil: null });
      expect(p.body.internet.dailyQuotaMb).toBe(1024);
      await request(http).delete(`/v1/children/${childId}/device/pause`).set(authA()).expect(200);
    });
  });

  describe('platform owner dashboard and router reports', () => {
    it('only the platform owner sees the admin area; others get 404', async () => {
      await request(http).get('/v1/admin/stats').expect(401);
      await request(http).get('/v1/admin/stats').set(authB()).expect(404);
      await request(http).get('/v1/admin/routers').set(authB()).expect(404);
      const meA = await request(http).get('/v1/me').set(authA()).expect(200);
      const meB = await request(http).get('/v1/me').set(authB()).expect(200);
      expect(meA.body.isAdmin).toBe(true);
      expect(meB.body.isAdmin).toBe(false);
    });

    it('counts families, children and devices', async () => {
      const res = await request(http).get('/v1/admin/stats').set(authA()).expect(200);
      expect(res.body.families).toBeGreaterThanOrEqual(2);
      expect(res.body.parents).toBeGreaterThanOrEqual(2);
      expect(res.body.children).toBeGreaterThanOrEqual(1);
      expect(res.body.devices.total).toBeGreaterThanOrEqual(1);
      expect(res.body.signups.daily).toHaveLength(30);
      const fams = await request(http).get('/v1/admin/families?q=parent.b').set(authA()).expect(200);
      expect(fams.body).toHaveLength(1);
      expect(fams.body[0].ownerEmail).toBe('parent.b@example.com');
    });

    it('a parent opening the Router section reports the model; the owner sees demand per model', async () => {
      const report = { vendor: 'Huawei', model: 'HG630 V2', firmware: 'V100R001', pageTitle: 'HG630 V2 Home Gateway' };
      await request(http).post('/v1/router-reports').set(authB()).send(report).expect(204);
      await request(http).post('/v1/router-reports').set(authB()).send(report).expect(204);
      await request(http).post('/v1/router-reports').set(authB()).send({ vendor: '' }).expect(400);
      await request(http).post('/v1/router-reports').send(report).expect(401);
      const res = await request(http).get('/v1/admin/routers').set(authA()).expect(200);
      const hg = res.body.models.find((m: any) => m.model === 'HG630 V2');
      expect(hg).toMatchObject({ vendor: 'Huawei', families: 1, opens: 2, supported: false });
      expect(res.body.recent[0]).toMatchObject({ email: 'parent.b@example.com', model: 'HG630 V2' });
    });

    it('reports the shape of an unsupported router page silently; the owner sees it under "needs support"', async () => {
      const pageMap = {
        forms: [{ action: '/cgi-bin/login.cgi', method: 'post', fields: [{ name: 'Username', type: 'text' }, { name: 'Password', type: 'password' }] }],
        paths: ['/index.asp', '/js/util.js'],
      };
      const report = { vendor: 'ZTE', model: 'H188A', firmware: 'V6.0.10', gateway: '192.168.1.1', loginPath: '/', pageMap };
      await request(http).post('/v1/router-reports').set(authB()).send(report).expect(204);
      // No room for values: an extra "value" key is refused, and a public address is dropped.
      const withValue = { ...pageMap, forms: [{ ...pageMap.forms[0], fields: [{ name: 'Password', type: 'password', value: 'secret' }] }] };
      await request(http).post('/v1/router-reports').set(authB()).send({ ...report, pageMap: withValue }).expect(400);
      await request(http).post('/v1/router-reports').set(authB()).send({ ...report, model: 'F670L', gateway: '8.8.8.8' }).expect(204);
      // A supported model does not appear in the list.
      await request(http).post('/v1/router-reports').set(authB()).send({ vendor: 'D-Link', model: 'DWR-M920', adapterId: 'realtek-boa' }).expect(204);

      await request(http).get('/v1/admin/routers').set(authB()).expect(404);
      const res = await request(http).get('/v1/admin/routers').set(authA()).expect(200);
      const zte = res.body.needSupport.find((m: any) => m.model === 'H188A');
      expect(zte).toMatchObject({ vendor: 'ZTE', families: 1, gateways: '192.168.1.1', loginPath: '/', pageMap });
      expect(res.body.needSupport.find((m: any) => m.model === 'F670L').gateways).toBeNull();
      expect(res.body.needSupport.find((m: any) => m.model === 'DWR-M920')).toBeUndefined();
      expect(JSON.stringify(res.body)).not.toContain('secret');
      const stats = await request(http).get('/v1/admin/stats').set(authA()).expect(200);
      expect(stats.body.routerModelsNeedSupport).toBeGreaterThanOrEqual(3);
    });

    it('after signing in to the router, the app sends the admin page map (names only); the owner can copy it', async () => {
      const adminMap = {
        pages: [
          { path: '/home.htm', forms: [] },
          { path: '/fw_mac.htm', forms: [{ action: '/boafrm/formFilter', method: 'post', fields: [{ name: 'mac', type: 'text' }, { name: 'enabled', type: 'checkbox' }] }] },
        ],
      };
      const body = { vendor: 'D-Link', model: 'DWR-M920', firmware: '', adminMap };
      await request(http).post('/v1/router-reports/admin-map').send(body).expect(401);
      await request(http).post('/v1/router-reports/admin-map').set(authB()).send({ ...body, adminMap: { pages: [{ path: '/x', forms: [], value: 'secret' }] } }).expect(400);
      await request(http).post('/v1/router-reports/admin-map').set(authB()).send(body).expect(204);
      const res = await request(http).get('/v1/admin/routers').set(authA()).expect(200);
      const dwr = res.body.models.find((m: any) => m.model === 'DWR-M920');
      expect(dwr.adminMap).toEqual(adminMap);
      expect(dwr.opens).toBe(1); // the map does not count as another visit
    });

    it('new families start a 30-day trial; the owner sees trial and paid counts and estimated income', async () => {
      const before = await request(http).get('/v1/admin/stats').set(authA()).expect(200);
      expect(before.body.subscriptions.trial).toBeGreaterThanOrEqual(2);
      expect(before.body.monthlyRevenue).toBeNull();
      const fam = (await request(http).get('/v1/admin/families?q=parent.b').set(authA()).expect(200)).body[0];
      expect(fam.status).toBe('trial');
      const days = (new Date(fam.trialEndsAt).getTime() - Date.now()) / 86_400_000;
      expect(days).toBeGreaterThan(29);
      expect(days).toBeLessThanOrEqual(30);

      await request(http).put('/v1/admin/settings/price').set(authB()).send({ monthly: 99 }).expect(404);
      await request(http).put('/v1/admin/settings/price').set(authA()).send({ monthly: -1 }).expect(400);
      await request(http).put('/v1/admin/settings/price').set(authA()).send({ monthly: 99 }).expect(200);
      await request(http).post(`/v1/admin/families/${fam.id}/subscription`).set(authB()).send({ months: 1 }).expect(404);
      const sub = await request(http).post(`/v1/admin/families/${fam.id}/subscription`).set(authA()).send({ months: 1 }).expect(200);
      expect(sub.body.status).toBe('active');
      const after = await request(http).get('/v1/admin/stats').set(authA()).expect(200);
      expect(after.body.subscriptions.active).toBe(before.body.subscriptions.active + 1);
      expect(after.body.price).toEqual({ monthly: 99, currency: 'EGP' });
      expect(after.body.monthlyRevenue).toBe(99 * after.body.subscriptions.active);
      const cancel = await request(http).post(`/v1/admin/families/${fam.id}/subscription`).set(authA()).send({ months: 0 }).expect(200);
      expect(cancel.body).toEqual({ status: 'trial', subscribedUntil: null });
    });

    it('one phone gets one free trial: re-linking it to a new account does not restart 30 days', async () => {
      const installId = 'ab'.repeat(32);
      const codeA = (await request(http).post(`/v1/children/${childId}/pairing-codes`).set(authA()).expect(201)).body.code;
      await request(http).post('/device/v1/enroll').send({ pairingCode: codeA, device: { model: 'Trial phone', installId } }).expect(201);
      await request(http).post('/device/v1/enroll').send({ pairingCode: 'XXXXXXXX', device: { installId: 'not-a-hash' } }).expect(400);
      // Pretend that phone's trial started 40 days ago.
      await pool.query(`UPDATE device_trials SET first_seen_at = now() - interval '40 days'`);
      const meB = (await request(http).get('/v1/me').set(authB()).expect(200)).body;
      const famB = meB.families[0].id;
      const childB = (await request(http).post(`/v1/families/${famB}/children`).set(authB()).send({ name: 'Trial kid', consent: { accepted: true, version: 'v1' } }).expect(201)).body;
      const codeB = (await request(http).post(`/v1/children/${childB.id}/pairing-codes`).set(authB()).expect(201)).body.code;
      await request(http).post('/device/v1/enroll').send({ pairingCode: codeB, device: { model: 'Trial phone', installId } }).expect(201);
      const fam = (await request(http).get('/v1/admin/families?q=parent.b').set(authA()).expect(200)).body[0];
      expect(fam.status).toBe('expired');
    });
  });

  describe('usage reports', () => {
    const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Cairo' }).format(new Date());

    it('accepts daily totals and re-sending overwrites instead of double counting', async () => {
      const payload = {
        days: [
          {
            localDate: today,
            apps: [
              { packageName: 'com.whatsapp', foregroundSeconds: 600, launches: 4 },
              { packageName: 'com.zhiliaoapp.musically', foregroundSeconds: 0, launches: 0, blockedAttempts: 3 },
            ],
            data: [
              { packageName: 'com.whatsapp', network: 'wifi', rxBytes: 1_000_000, txBytes: 200_000 },
              { packageName: 'com.whatsapp', network: 'mobile', rxBytes: 500_000, txBytes: 0 },
            ],
          },
        ],
      };
      await request(http).post('/device/v1/usage').set(dev()).send(payload).expect(200);
      payload.days[0].apps[0].foregroundSeconds = 900;
      await request(http).post('/device/v1/usage').set(dev()).send(payload).expect(200);
      const r = await request(http).get(`/v1/children/${childId}/usage`).set(authA()).expect(200);
      expect(r.body.date).toBe(today);
      expect(r.body.totals).toEqual({ screenSeconds: 900, wifiBytes: 1_200_000, mobileBytes: 500_000, blockedAttempts: 3 });
      expect(r.body.apps[0]).toMatchObject({ packageName: 'com.whatsapp', label: 'WhatsApp', foregroundSeconds: 900 });
      const family = await request(http).get(`/v1/families/${familyA}/children`).set(authA()).expect(200);
      expect(family.body[0].today).toEqual({ screenSeconds: 900, dataBytes: 1_700_000 });
    });

    it('returns a 7-day series', async () => {
      const r = await request(http).get(`/v1/children/${childId}/usage/week`).set(authA()).expect(200);
      expect(r.body.days).toHaveLength(7);
      expect(r.body.days[6]).toEqual({ date: today, screenSeconds: 900, dataBytes: 1_700_000 });
    });

    it('rejects dates far in the past', async () => {
      await request(http).post('/device/v1/usage').set(dev()).send({ days: [{ localDate: '2020-01-01', apps: [] }] }).expect(400);
    });
  });

  describe('events, offline detection and retirement', () => {
    it('device events create parent alerts', async () => {
      await request(http).post('/device/v1/events').set(dev()).send({ events: [{ type: 'vpn_revoked', occurredAt: new Date().toISOString() }] }).expect(200);
      const n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      expect(n.body.items[0].type).toBe('vpn_revoked');
      expect(n.body.unreadCount).toBeGreaterThan(0);
      await request(http).post('/v1/notifications/read-all').set(authA()).expect(204);
      expect((await request(http).get('/v1/notifications').set(authA())).body.unreadCount).toBe(0);
    });

    it('a silent device is reported offline once, and online again when it reconnects', async () => {
      await pool.query("UPDATE devices SET last_seen_at = now() - interval '2 hours' WHERE id = $1", [deviceId]);
      const svc = app.get(NotificationsService);
      expect(await svc.detectOfflineDevices()).toBe(1);
      expect(await svc.detectOfflineDevices()).toBe(0);
      await request(http).post('/device/v1/heartbeat').set(dev()).send({ permissions: {} }).expect(200);
      const n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      expect(n.body.items.slice(0, 2).map((i: any) => i.type)).toEqual(['device_online', 'device_offline']);
    });

    it('records battery + uninstall protection and shows them to the parent', async () => {
      await request(http)
        .post('/device/v1/heartbeat')
        .set(dev())
        .send({ permissions: {}, battery: { level: 64, charging: true }, uninstallProtection: true })
        .expect(200);
      const devices = await request(http).get(`/v1/children/${childId}/devices`).set(authA()).expect(200);
      expect(devices.body[0]).toMatchObject({ online: true, offlineReason: null, battery: { level: 64, charging: true }, uninstallProtection: true });
    });

    it('explains silence: phone switched off', async () => {
      await request(http).post('/device/v1/events').set(dev()).send({ events: [{ type: 'device_shutdown', occurredAt: new Date().toISOString() }] }).expect(200);
      await pool.query("UPDATE devices SET last_seen_at = now() - interval '45 minutes', last_shutdown_at = now() - interval '45 minutes' WHERE id = $1", [deviceId]);
      expect(await app.get(NotificationsService).detectOfflineDevices()).toBe(1);
      const n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      expect(n.body.items[0]).toMatchObject({ type: 'device_offline', payload: { reason: 'shutdown' } });
      const devices = await request(http).get(`/v1/children/${childId}/devices`).set(authA()).expect(200);
      expect(devices.body[0]).toMatchObject({ online: false, offlineReason: 'shutdown' });
    });

    it('explains silence: battery was almost empty; then a second alert after 24 h', async () => {
      await request(http).post('/device/v1/heartbeat').set(dev()).send({ permissions: {}, battery: { level: 3, charging: false } }).expect(200);
      await pool.query("UPDATE devices SET last_seen_at = now() - interval '25 hours', last_shutdown_at = NULL WHERE id = $1", [deviceId]);
      expect(await app.get(NotificationsService).detectOfflineDevices()).toBe(2);
      const n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      const types = n.body.items.slice(0, 2).map((i: any) => i.type).sort();
      expect(types).toEqual(['device_offline', 'device_offline_long']);
      expect(n.body.items.find((i: any) => i.type === 'device_offline').payload.reason).toBe('battery');
      // Contact resets both alerts and reports how long it was gone.
      await request(http).post('/device/v1/heartbeat').set(dev()).send({ permissions: {}, battery: { level: 40, charging: true } }).expect(200);
      const after = await request(http).get('/v1/notifications').set(authA()).expect(200);
      expect(after.body.items[0].type).toBe('device_online');
      expect(after.body.items[0].payload.offlineMinutes).toBeGreaterThanOrEqual(1499);
    });

    it('per-child offline threshold is respected', async () => {
      await request(http).put(`/v1/children/${childId}/settings`).set(authA()).send({ offlineAlertMinutes: 120 }).expect(200);
      const child = await request(http).get(`/v1/children/${childId}`).set(authA()).expect(200);
      expect(child.body.offlineAlertMinutes).toBe(120);
      await pool.query("UPDATE devices SET last_seen_at = now() - interval '90 minutes' WHERE id = $1", [deviceId]);
      expect(await app.get(NotificationsService).detectOfflineDevices()).toBe(0);
      await pool.query("UPDATE devices SET last_seen_at = now() - interval '121 minutes' WHERE id = $1", [deviceId]);
      expect(await app.get(NotificationsService).detectOfflineDevices()).toBe(1);
      await request(http).put(`/v1/children/${childId}/settings`).set(authA()).send({ offlineAlertMinutes: 2 }).expect(400);
      await request(http).post('/device/v1/heartbeat').set(dev()).send({ permissions: {} }).expect(200);
    });

    it('alerts when uninstall protection is switched off and when the phone restarts', async () => {
      const at = new Date().toISOString();
      await request(http)
        .post('/device/v1/events')
        .set(dev())
        .send({ events: [{ type: 'admin_disabled', occurredAt: at }, { type: 'device_booted', occurredAt: at }] })
        .expect(200);
      const n = await request(http).get('/v1/notifications').set(authA()).expect(200);
      const types = n.body.items.slice(0, 2).map((i: any) => i.type).sort();
      expect(types).toEqual(['device_rebooted', 'uninstall_protection_off']);
    });

    it('server-info returns addresses for the pairing QR code', async () => {
      const r = await request(http).get('/v1/server-info').expect(200);
      expect(r.body).toHaveProperty('lanUrls');
      expect(r.body).toHaveProperty('publicUrl', null);
    });

    it('remote uninstall: the phone is told DEVICE_UNINSTALL; other parents cannot do it', async () => {
      const code = (await request(http).post(`/v1/children/${childId}/pairing-codes`).set(authA()).expect(201)).body.code;
      const second = (await request(http).post('/device/v1/enroll').send({ pairingCode: code, device: { model: 'Second phone' } }).expect(201)).body;
      await request(http).post(`/v1/devices/${second.deviceId}/uninstall`).set(authB()).expect(404);
      await request(http).post(`/v1/devices/${second.deviceId}/uninstall`).set(authA()).expect(202);
      const res = await request(http).get('/device/v1/policy').set({ Authorization: `Device ${second.deviceToken}` }).expect(401);
      expect(res.body.error.code).toBe('DEVICE_UNINSTALL');
      const devices = await request(http).get(`/v1/children/${childId}/devices`).set(authA()).expect(200);
      expect(devices.body.find((d: any) => d.id === second.deviceId)).toBeUndefined();
    });

    it('a retired device can no longer sync', async () => {
      await request(http).delete(`/v1/devices/${deviceId}`).set(authA()).expect(204);
      const res = await request(http).get('/device/v1/policy').set(dev()).expect(401);
      expect(res.body.error.code).toBe('DEVICE_RETIRED');
    });
  });
});
