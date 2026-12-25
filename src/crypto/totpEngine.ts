/**
 * Pure WebCrypto RFC 6238 / RFC 4226 TOTP Engine (Zero external dependencies).
 *
 * 100% compatible with:
 * - Apple Passwords / iCloud Keychain (iOS 15+, iPadOS, macOS — native QR & otpauth:// support)
 * - Google Authenticator (iOS & Android)
 * - Microsoft Authenticator, Authy, 1Password, Bitwarden, Proton Pass
 */

const BASE32_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
const RECOVERY_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const textEncoder = new TextEncoder();

export function normalizeBase32(raw: string): string {
  return raw.toUpperCase().replace(/[^A-Z2-7]/g, '');
}

export function formatTotpSecret(rawSecret: string): string {
  const clean = normalizeBase32(rawSecret);
  return clean.replace(/(.{4})(?=.)/g, '$1 ');
}

export function base32Encode(bytes: Uint8Array): string {
  let bits = 0;
  let value = 0;
  let out = '';
  for (let i = 0; i < bytes.length; i++) {
    value = (value << 8) | bytes[i];
    bits += 8;
    while (bits >= 5) {
      out += BASE32_ALPHABET[(value >>> (bits - 5)) & 0x1f];
      bits -= 5;
    }
  }
  if (bits > 0) {
    out += BASE32_ALPHABET[(value << (5 - bits)) & 0x1f];
  }
  return out;
}

export function base32Decode(raw: string): Uint8Array {
  const clean = normalizeBase32(raw);
  let bits = 0;
  let value = 0;
  const out: number[] = [];
  for (let i = 0; i < clean.length; i++) {
    const idx = BASE32_ALPHABET.indexOf(clean[i]);
    if (idx === -1) continue;
    value = (value << 5) | idx;
    bits += 5;
    if (bits >= 8) {
      out.push((value >>> (bits - 8)) & 0xff);
      bits -= 8;
    }
  }
  return new Uint8Array(out);
}

/**
 * Generates a 160-bit (20-byte) CSPRNG TOTP secret encoded as 32 Base32 characters.
 */
export function generateTotpSecretBase32(): string {
  const bytes = new Uint8Array(20);
  crypto.getRandomValues(bytes);
  return base32Encode(bytes);
}

/**
 * Builds a standard otpauth:// URI recognized natively by Apple Passwords & Google Authenticator.
 */
export function buildTotpOtpAuthUri(
  accountName: string,
  secretBase32: string,
  issuer = 'AdminHub'
): string {
  const cleanSecret = normalizeBase32(secretBase32);
  const label = `${encodeURIComponent(issuer)}:${encodeURIComponent(accountName.trim() || 'Parent')}`;
  return `otpauth://totp/${label}?secret=${cleanSecret}&issuer=${encodeURIComponent(issuer)}&algorithm=SHA1&digits=6&period=30`;
}

function constantTimeStrEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

/**
 * Computes a 6-digit HOTP/TOTP value for a given 64-bit counter step using WebCrypto HMAC-SHA1.
 */
export async function computeTotpAtCounter(
  secretBase32: string,
  counter: number
): Promise<string> {
  const keyBytes = base32Decode(secretBase32);
  if (keyBytes.length < 10) {
    throw new Error('Clé TOTP invalide.');
  }
  const hmacKey = await crypto.subtle.importKey(
    'raw',
    keyBytes as BufferSource,
    { name: 'HMAC', hash: 'SHA-1' },
    false,
    ['sign']
  );

  const counterBuf = new ArrayBuffer(8);
  const view = new DataView(counterBuf);
  const high = Math.floor(counter / 0x100000000);
  const low = counter >>> 0;
  view.setUint32(0, high, false);
  view.setUint32(4, low, false);

  const sig = new Uint8Array(await crypto.subtle.sign('HMAC', hmacKey, counterBuf));
  const offset = sig[sig.length - 1] & 0x0f;
  const binCode =
    ((sig[offset] & 0x7f) << 24) |
    ((sig[offset + 1] & 0xff) << 16) |
    ((sig[offset + 2] & 0xff) << 8) |
    (sig[offset + 3] & 0xff);
  return String(binCode % 1_000_000).padStart(6, '0');
}

export async function generateCurrentTotpCode(
  secretBase32: string,
  nowMs = Date.now()
): Promise<string> {
  const step = Math.floor(nowMs / 30_000);
  return computeTotpAtCounter(secretBase32, step);
}

/**
 * Verifies a 6-digit TOTP code with ±1 step (±30s) clock-skew tolerance in constant time.
 */
export async function verifyTotpCode(
  secretBase32: string,
  rawCode: string,
  windowSteps = 1,
  nowMs = Date.now()
): Promise<boolean> {
  const digits = rawCode.replace(/\D/g, '');
  if (digits.length !== 6) return false;
  const baseStep = Math.floor(nowMs / 30_000);
  let matched = false;
  for (let delta = -windowSteps; delta <= windowSteps; delta++) {
    try {
      const candidate = await computeTotpAtCounter(secretBase32, baseStep + delta);
      if (constantTimeStrEqual(candidate, digits)) {
        matched = true;
      }
    } catch {
      return false;
    }
  }
  return matched;
}

export function normalizeRecoveryCode(raw: string): string {
  return raw.toUpperCase().replace(/[^A-Z0-9]/g, '');
}

export function generateRecoveryCodes(count = 8): string[] {
  const codes: string[] = [];
  for (let i = 0; i < count; i++) {
    const rnd = new Uint8Array(8);
    crypto.getRandomValues(rnd);
    let part = '';
    for (let j = 0; j < 8; j++) {
      part += RECOVERY_ALPHABET[rnd[j] % RECOVERY_ALPHABET.length];
    }
    codes.push(`${part.slice(0, 4)}-${part.slice(4, 8)}`);
  }
  return codes;
}

export async function hashRecoveryCode(rawCode: string): Promise<string> {
  const clean = normalizeRecoveryCode(rawCode);
  const digest = await crypto.subtle.digest(
    'SHA-256',
    textEncoder.encode(`adminhub-totp-recovery-v1:${clean}`)
  );
  const arr = new Uint8Array(digest);
  let hex = '';
  for (let i = 0; i < arr.length; i++) {
    hex += arr[i].toString(16).padStart(2, '0');
  }
  return hex;
}
