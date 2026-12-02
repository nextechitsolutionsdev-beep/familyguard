import { hashPassword, normalizeCode, pairingCode, verifyPassword } from '../src/common/crypto';
import { isActive } from '../src/policy/policy.service';

describe('password hashing', () => {
  it('verifies the right password and rejects a wrong one', async () => {
    const hash = await hashPassword('correct horse battery');
    expect(hash.startsWith('scrypt$')).toBe(true);
    expect(await verifyPassword('correct horse battery', hash)).toBe(true);
    expect(await verifyPassword('wrong password', hash)).toBe(false);
  });

  it('produces different hashes for the same password (random salt)', async () => {
    expect(await hashPassword('same-password')).not.toEqual(await hashPassword('same-password'));
  });

  it('rejects malformed stored hashes', async () => {
    expect(await verifyPassword('x', 'not-a-hash')).toBe(false);
  });
});

describe('pairing codes', () => {
  it('uses only unambiguous characters', () => {
    for (let i = 0; i < 200; i++) expect(pairingCode()).toMatch(/^[A-HJKMNP-Z2-9]{8}$/);
  });

  it('normalizes what the user types', () => {
    expect(normalizeCode(' ab3d-ef9h ')).toBe('AB3DEF9H');
  });
});

describe('pause activity', () => {
  const now = new Date('2026-01-01T10:00:00Z');
  it('is active when on with no end', () => expect(isActive(true, null, now)).toBe(true));
  it('is active before its end', () => expect(isActive(true, new Date('2026-01-01T11:00:00Z'), now)).toBe(true));
  it('is inactive after its end', () => expect(isActive(true, new Date('2026-01-01T09:00:00Z'), now)).toBe(false));
  it('is inactive when off', () => expect(isActive(false, null, now)).toBe(false));
});
