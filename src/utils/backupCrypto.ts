/**
 * Passphrase-encrypted backup envelope (AES-256-GCM + PBKDF2-SHA256).
 *
 * Ciphertext here is real authenticated encryption, never an encoding: a
 * tampered file fails the GCM tag check loudly, and a forgotten passphrase
 * loses only this file (the plain backup path is untouched).
 *
 * Primitives seam: production uses react-native-quick-crypto through a lazy
 * require at call time, so this module imports cleanly under `node --test`
 * (which injects node:crypto primitives instead). Both libraries expose the
 * Node.js crypto shapes used below and are adapted to plain Uint8Array
 * results; quick-crypto returns Buffer (a Uint8Array subclass), so copying
 * into a fresh Uint8Array makes the results identical on both runtimes.
 *
 * The passphrase is never stored, persisted, or logged by this module — it
 * exists only in the caller's memory for the duration of one call.
 */

export interface CipherHandle {
  update(data: Uint8Array): Uint8Array;
  final(): Uint8Array;
  getAuthTag(): Uint8Array;
  setAAD?(data: Uint8Array): void;
}

export interface DecipherHandle {
  update(data: Uint8Array): Uint8Array;
  final(): Uint8Array;
  setAuthTag(tag: Uint8Array): void;
  setAAD?(data: Uint8Array): void;
}

export interface CryptoPrimitives {
  pbkdf2Sync(
    password: string,
    salt: Uint8Array,
    iterations: number,
    keylen: number,
    digest: 'sha256',
  ): Uint8Array;
  createCipheriv(algorithm: 'aes-256-gcm', key: Uint8Array, iv: Uint8Array): CipherHandle;
  createDecipheriv(algorithm: 'aes-256-gcm', key: Uint8Array, iv: Uint8Array): DecipherHandle;
  randomBytes(n: number): Uint8Array;
}

export type DecryptBackupResult =
  | { ok: true; plaintext: string }
  | { ok: false; error: 'wrong-passphrase' | 'corrupt' };

export const BACKUP_ENVELOPE_APP = 'kharcha-backup';
export const BACKUP_ENVELOPE_VERSION = 1;
// OWASP cheatsheet guidance: PBKDF2-HMAC-SHA256 = 600_000 iterations.
// Iterations are stored per-file, so raising this only affects new
// encryptions — older envelopes keep decrypting at their stored count.
export const PBKDF2_ITERATIONS = 600000;
// Encrypt-side floor only. Decrypt deliberately stays empty-only so legacy
// backups minted with a shorter passphrase still open.
export const MIN_PASSPHRASE_LENGTH = 12;

const CIPHER_ALGORITHM = 'aes-256-gcm';
const KDF_NAME = 'pbkdf2-sha256';
const KEY_LENGTH = 32;
const SALT_LENGTH = 16;
const IV_LENGTH = 12;
const TAG_LENGTH = 16;
// Bound the work a crafted file can demand before any key derivation runs.
const MAX_ITERATIONS = 2000000;
// Binds ciphertext to this envelope purpose so a blob minted for another
// context cannot be replayed as a backup even with the same passphrase.
const AAD_TEXT = 'kharcha-backup:v1';

interface BackupEnvelope {
  app: string;
  version: number;
  cipher: string;
  kdf: string;
  iterations: number;
  salt: string;
  iv: string;
  tag: string;
  data: string;
}

/* ---------------- default primitives (lazy native require) ---------------- */

interface QuickCryptoModule {
  pbkdf2Sync(
    password: string,
    salt: Uint8Array,
    iterations: number,
    keylen: number,
    digest: string,
  ): Uint8Array;
  createCipheriv(algorithm: string, key: Uint8Array, iv: Uint8Array): {
    update(data: Uint8Array): Uint8Array;
    final(): Uint8Array;
    getAuthTag(): Uint8Array;
    setAAD(data: Uint8Array): void;
  };
  createDecipheriv(algorithm: string, key: Uint8Array, iv: Uint8Array): {
    update(data: Uint8Array): Uint8Array;
    final(): Uint8Array;
    setAuthTag(tag: Uint8Array): void;
    setAAD(data: Uint8Array): void;
  };
  randomBytes(size: number): Uint8Array;
}

let cachedPrimitives: CryptoPrimitives | null = null;

function defaultPrimitives(): CryptoPrimitives {
  if (cachedPrimitives) return cachedPrimitives;
  // Lazy require: a top-level native import would break `node --test`
  // importing this file with injected node:crypto primitives.
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  const mod = require('react-native-quick-crypto') as {
    default?: QuickCryptoModule;
  } & QuickCryptoModule;
  const qc = (mod.default ?? mod) as QuickCryptoModule;
  cachedPrimitives = {
    pbkdf2Sync: (password, salt, iterations, keylen, digest) =>
      new Uint8Array(qc.pbkdf2Sync(password, salt, iterations, keylen, digest)),
    createCipheriv: (_algorithm, key, iv) => {
      const cipher = qc.createCipheriv(CIPHER_ALGORITHM, key, iv);
      return {
        update: (data) => new Uint8Array(cipher.update(data)),
        final: () => new Uint8Array(cipher.final()),
        getAuthTag: () => new Uint8Array(cipher.getAuthTag()),
        setAAD: (data) => {
          cipher.setAAD(data);
        },
      };
    },
    createDecipheriv: (_algorithm, key, iv) => {
      const decipher = qc.createDecipheriv(CIPHER_ALGORITHM, key, iv);
      return {
        update: (data) => new Uint8Array(decipher.update(data)),
        final: () => new Uint8Array(decipher.final()),
        setAuthTag: (tag) => {
          decipher.setAuthTag(tag);
        },
        setAAD: (data) => {
          decipher.setAAD(data);
        },
      };
    },
    randomBytes: (n) => new Uint8Array(qc.randomBytes(n)),
  };
  return cachedPrimitives;
}

/* ---------------- base64 (no Buffer: works in Hermes and Node) ---------------- */

const B64_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
const B64_LOOKUP: Record<string, number> = Object.create(null);
for (let i = 0; i < B64_ALPHABET.length; i += 1) B64_LOOKUP[B64_ALPHABET[i]] = i;

export function base64Encode(bytes: Uint8Array): string {
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const remaining = bytes.length - i;
    const b0 = bytes[i];
    const b1 = remaining > 1 ? bytes[i + 1] : 0;
    const b2 = remaining > 2 ? bytes[i + 2] : 0;
    out += B64_ALPHABET[b0 >> 2];
    out += B64_ALPHABET[((b0 & 0x03) << 4) | (b1 >> 4)];
    out += remaining > 1 ? B64_ALPHABET[((b1 & 0x0f) << 2) | (b2 >> 6)] : '=';
    out += remaining > 2 ? B64_ALPHABET[b2 & 0x3f] : '=';
  }
  return out;
}

export function base64Decode(text: string): Uint8Array {
  if (typeof text !== 'string') throw new TypeError('base64 input must be a string');
  let padding = 0;
  while (padding < text.length && text[text.length - 1 - padding] === '=') padding += 1;
  if (padding > 2) throw new TypeError('invalid base64 padding');
  const body = padding > 0 ? text.slice(0, text.length - padding) : text;
  if (body.length % 4 === 1) throw new TypeError('invalid base64 length');
  const out: number[] = [];
  let accumulator = 0;
  let accumulatorBits = 0;
  for (let i = 0; i < body.length; i += 1) {
    const value = B64_LOOKUP[body[i]];
    if (value === undefined) throw new TypeError('invalid base64 character');
    accumulator = (accumulator << 6) | value;
    accumulatorBits += 6;
    if (accumulatorBits >= 8) {
      accumulatorBits -= 8;
      out.push((accumulator >> accumulatorBits) & 0xff);
      accumulator &= (1 << accumulatorBits) - 1;
    }
  }
  return new Uint8Array(out);
}

/* ---------------- helpers ---------------- */

function concatBytes(parts: Uint8Array[]): Uint8Array {
  const total = parts.reduce((sum, part) => sum + part.length, 0);
  const out = new Uint8Array(total);
  let offset = 0;
  for (const part of parts) {
    out.set(part, offset);
    offset += part.length;
  }
  return out;
}

function parseEnvelope(envelopeJson: string): BackupEnvelope | null {
  let parsed: unknown;
  try {
    parsed = JSON.parse(envelopeJson);
  } catch {
    return null;
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
  const env = parsed as Record<string, unknown>;
  if (
    env.app !== BACKUP_ENVELOPE_APP ||
    env.version !== BACKUP_ENVELOPE_VERSION ||
    env.cipher !== CIPHER_ALGORITHM ||
    env.kdf !== KDF_NAME ||
    typeof env.iterations !== 'number' ||
    !Number.isInteger(env.iterations) ||
    env.iterations < 1 ||
    env.iterations > MAX_ITERATIONS ||
    typeof env.salt !== 'string' ||
    typeof env.iv !== 'string' ||
    typeof env.tag !== 'string' ||
    typeof env.data !== 'string'
  ) {
    return null;
  }
  return env as unknown as BackupEnvelope;
}

/* ---------------- public API ---------------- */

/**
 * Encrypts a backup JSON string into the envelope JSON string.
 * Throws TypeError('empty-passphrase') for an empty passphrase: an
 * unprotected backup must use the plain Backup JSON path, never this one.
 * Throws TypeError('short-passphrase') below MIN_PASSPHRASE_LENGTH.
 * Decrypt has no such floor (legacy backups with short passphrases must
 * still open); the floor here protects NEW files from offline guessing.
 */
export function encryptBackup(
  plaintextJson: string,
  passphrase: string,
  prims: CryptoPrimitives = defaultPrimitives(),
): string {
  if (passphrase.length === 0) throw new TypeError('empty-passphrase');
  if (passphrase.length < MIN_PASSPHRASE_LENGTH) throw new TypeError('short-passphrase');
  const salt = prims.randomBytes(SALT_LENGTH);
  const iv = prims.randomBytes(IV_LENGTH);
  const key = prims.pbkdf2Sync(passphrase, salt, PBKDF2_ITERATIONS, KEY_LENGTH, 'sha256');
  const cipher = prims.createCipheriv(CIPHER_ALGORITHM, key, iv);
  cipher.setAAD?.(new TextEncoder().encode(AAD_TEXT));
  const body = concatBytes([
    cipher.update(new TextEncoder().encode(plaintextJson)),
    cipher.final(),
  ]);
  const tag = cipher.getAuthTag();
  const envelope: BackupEnvelope = {
    app: BACKUP_ENVELOPE_APP,
    version: BACKUP_ENVELOPE_VERSION,
    cipher: CIPHER_ALGORITHM,
    kdf: KDF_NAME,
    iterations: PBKDF2_ITERATIONS,
    salt: base64Encode(salt),
    iv: base64Encode(iv),
    tag: base64Encode(tag),
    data: base64Encode(body),
  };
  return JSON.stringify(envelope);
}

/**
 * Decrypts an envelope. Parse/shape/base64 problems report 'corrupt'.
 * A failed GCM tag check reports 'wrong-passphrase': GCM cannot separate a
 * wrong key from tampered ciphertext/tag, so callers must not claim to.
 * UI copy should read "Wrong passphrase or damaged file".
 */
export function decryptBackup(
  envelopeJson: string,
  passphrase: string,
  prims: CryptoPrimitives = defaultPrimitives(),
): DecryptBackupResult {
  const env = parseEnvelope(envelopeJson);
  if (!env) return { ok: false, error: 'corrupt' };
  let salt: Uint8Array;
  let iv: Uint8Array;
  let tag: Uint8Array;
  let data: Uint8Array;
  try {
    salt = base64Decode(env.salt);
    iv = base64Decode(env.iv);
    tag = base64Decode(env.tag);
    data = base64Decode(env.data);
  } catch {
    return { ok: false, error: 'corrupt' };
  }
  if (salt.length !== SALT_LENGTH || iv.length !== IV_LENGTH || tag.length !== TAG_LENGTH) {
    return { ok: false, error: 'corrupt' };
  }
  if (passphrase.length === 0) return { ok: false, error: 'wrong-passphrase' };
  const key = prims.pbkdf2Sync(passphrase, salt, env.iterations, KEY_LENGTH, 'sha256');
  const decipher = prims.createDecipheriv(CIPHER_ALGORITHM, key, iv);
  decipher.setAAD?.(new TextEncoder().encode(AAD_TEXT));
  decipher.setAuthTag(tag);
  let plaintextBytes: Uint8Array;
  try {
    plaintextBytes = concatBytes([decipher.update(data), decipher.final()]);
  } catch {
    return { ok: false, error: 'wrong-passphrase' };
  }
  try {
    return { ok: true, plaintext: new TextDecoder('utf-8', { fatal: true }).decode(plaintextBytes) };
  } catch {
    return { ok: false, error: 'corrupt' };
  }
}
