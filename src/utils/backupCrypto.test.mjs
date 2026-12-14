import test from 'node:test';
import assert from 'node:assert/strict';
import {
  createCipheriv,
  createDecipheriv,
  pbkdf2Sync,
  randomBytes,
} from 'node:crypto';
import {
  PBKDF2_ITERATIONS,
  base64Decode,
  base64Encode,
  decryptBackup,
  encryptBackup,
} from './backupCrypto.ts';

// DI seam: node:crypto primitives adapted to the same plain-Uint8Array
// shapes the quick-crypto adapter produces in the app.
const nodePrims = {
  pbkdf2Sync: (password, salt, iterations, keylen, digest) =>
    new Uint8Array(pbkdf2Sync(password, salt, iterations, keylen, digest)),
  createCipheriv: (_algorithm, key, iv) => {
    const cipher = createCipheriv('aes-256-gcm', key, iv);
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
    const decipher = createDecipheriv('aes-256-gcm', key, iv);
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
  randomBytes: (n) => new Uint8Array(randomBytes(n)),
};

const PLAINTEXT = JSON.stringify({
  transactions: [{ id: 't1', merchant: 'Café ₹ — “chai”', note: 'emoji 🔐 and ünïcode' }],
  monthlyLimitPaise: 500000,
});
const PASSPHRASE = 'correct horse battery staple';

function flipFirstByte(b64) {
  const bytes = base64Decode(b64);
  bytes[0] ^= 0xff;
  return base64Encode(bytes);
}

test('base64 helpers match known vectors', () => {
  const vectors = [
    ['', ''],
    ['f', 'Zg=='],
    ['fo', 'Zm8='],
    ['foo', 'Zm9v'],
    ['foob', 'Zm9vYg=='],
    ['fooba', 'Zm9vYmE='],
    ['foobar', 'Zm9vYmFy'],
  ];
  for (const [raw, encoded] of vectors) {
    assert.equal(base64Encode(new TextEncoder().encode(raw)), encoded);
    assert.equal(new TextDecoder().decode(base64Decode(encoded)), raw);
  }
  // All byte values round-trip without Buffer on either side.
  const allBytes = new Uint8Array(256);
  for (let i = 0; i < 256; i += 1) allBytes[i] = i;
  assert.deepEqual(base64Decode(base64Encode(allBytes)), allBytes);
  assert.throws(() => base64Decode('not!base64'), TypeError);
  assert.throws(() => base64Decode('AAAAA'), TypeError);
});

test('encrypt/decrypt round-trips unicode backup JSON', () => {
  const envelopeJson = encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims);
  const result = decryptBackup(envelopeJson, PASSPHRASE, nodePrims);
  assert.deepEqual(result, { ok: true, plaintext: PLAINTEXT });
});

test('envelope records algorithm, kdf, iterations, salt and iv sizes', () => {
  const env = JSON.parse(encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims));
  assert.equal(env.app, 'kharcha-backup');
  assert.equal(env.version, 1);
  assert.equal(env.cipher, 'aes-256-gcm');
  assert.equal(env.kdf, 'pbkdf2-sha256');
  assert.equal(env.iterations, PBKDF2_ITERATIONS);
  assert.equal(env.iterations, 600000);
  assert.equal(base64Decode(env.salt).length, 16);
  assert.equal(base64Decode(env.iv).length, 12);
  assert.equal(base64Decode(env.tag).length, 16);
  assert.ok(base64Decode(env.data).length > 0);
  // Random salt/iv per export: same input never encrypts identically twice.
  const again = JSON.parse(encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims));
  assert.notEqual(again.salt, env.salt);
  assert.notEqual(again.data, env.data);
});

test('wrong passphrase reports wrong-passphrase', () => {
  const envelopeJson = encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims);
  assert.deepEqual(decryptBackup(envelopeJson, 'a different passphrase', nodePrims), {
    ok: false,
    error: 'wrong-passphrase',
  });
});

test('flipped ciphertext byte fails authentication', () => {
  const env = JSON.parse(encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims));
  env.data = flipFirstByte(env.data);
  assert.deepEqual(decryptBackup(JSON.stringify(env), PASSPHRASE, nodePrims), {
    ok: false,
    error: 'wrong-passphrase',
  });
});

test('flipped auth tag fails authentication', () => {
  const env = JSON.parse(encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims));
  env.tag = flipFirstByte(env.tag);
  assert.deepEqual(decryptBackup(JSON.stringify(env), PASSPHRASE, nodePrims), {
    ok: false,
    error: 'wrong-passphrase',
  });
});

test('corrupt JSON and malformed envelopes report corrupt', () => {
  assert.deepEqual(decryptBackup('{not json', PASSPHRASE, nodePrims), {
    ok: false,
    error: 'corrupt',
  });
  assert.deepEqual(decryptBackup('null', PASSPHRASE, nodePrims), {
    ok: false,
    error: 'corrupt',
  });
  assert.deepEqual(decryptBackup('{"transactions":[]}', PASSPHRASE, nodePrims), {
    ok: false,
    error: 'corrupt',
  });

  const good = JSON.parse(encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims));
  const mutations = [
    (env) => delete env.salt,
    (env) => {
      env.app = 'other-app';
    },
    (env) => {
      env.version = 2;
    },
    (env) => {
      env.cipher = 'aes-256-cbc';
    },
    (env) => {
      env.kdf = 'pbkdf2-sha512';
    },
    (env) => {
      env.iterations = 0;
    },
    (env) => {
      env.iterations = 999999999;
    },
    (env) => {
      env.salt = '!!!not-base64!!!';
    },
    (env) => {
      env.iv = base64Encode(new TextEncoder().encode('short'));
    },
    (env) => {
      env.tag = base64Encode(new Uint8Array(8));
    },
    (env) => {
      env.data = 42;
    },
  ];
  for (const mutate of mutations) {
    const env = { ...good };
    mutate(env);
    assert.deepEqual(decryptBackup(JSON.stringify(env), PASSPHRASE, nodePrims), {
      ok: false,
      error: 'corrupt',
    });
  }
});

// Builds an envelope by hand at a chosen iteration count / passphrase so
// legacy-format fixtures (210k iterations, short passphrase) can be fed to
// decryptBackup without going through encryptBackup's current floors.
function makeEnvelope({ iterations, passphrase }) {
  const salt = nodePrims.randomBytes(16);
  const iv = nodePrims.randomBytes(12);
  const key = nodePrims.pbkdf2Sync(passphrase, salt, iterations, 32, 'sha256');
  const cipher = nodePrims.createCipheriv('aes-256-gcm', key, iv);
  cipher.setAAD(new TextEncoder().encode('kharcha-backup:v1'));
  const body = new Uint8Array([
    ...cipher.update(new TextEncoder().encode(PLAINTEXT)),
    ...cipher.final(),
  ]);
  return JSON.stringify({
    app: 'kharcha-backup',
    version: 1,
    cipher: 'aes-256-gcm',
    kdf: 'pbkdf2-sha256',
    iterations,
    salt: base64Encode(salt),
    iv: base64Encode(iv),
    tag: base64Encode(cipher.getAuthTag()),
    data: base64Encode(body),
  });
}

test('encrypt throws on passphrases shorter than 12 characters', () => {
  for (const short of ['a', '12345678', '12345678901']) {
    assert.throws(
      () => encryptBackup(PLAINTEXT, short, nodePrims),
      (err) => err instanceof TypeError && err.message === 'short-passphrase',
      `passphrase of length ${short.length} must throw short-passphrase`,
    );
  }
  // Exactly 12 characters is accepted.
  const envelopeJson = encryptBackup(PLAINTEXT, '123456789012', nodePrims);
  assert.deepEqual(decryptBackup(envelopeJson, '123456789012', nodePrims), {
    ok: true,
    plaintext: PLAINTEXT,
  });
});

test('decrypt opens legacy 210k-iteration envelopes (iterations are file-stored)', () => {
  const legacy = makeEnvelope({ iterations: 210000, passphrase: PASSPHRASE });
  assert.equal(JSON.parse(legacy).iterations, 210000);
  assert.deepEqual(decryptBackup(legacy, PASSPHRASE, nodePrims), {
    ok: true,
    plaintext: PLAINTEXT,
  });
});

test('decrypt has no length floor: legacy short passphrases still open their backups', () => {
  const legacyShort = makeEnvelope({ iterations: 210000, passphrase: 'abc123' });
  assert.deepEqual(decryptBackup(legacyShort, 'abc123', nodePrims), {
    ok: true,
    plaintext: PLAINTEXT,
  });
});

test('empty passphrase throws on encrypt and never decrypts', () => {
  assert.throws(
    () => encryptBackup(PLAINTEXT, '', nodePrims),
    (err) => err instanceof TypeError && err.message === 'empty-passphrase',
  );
  const envelopeJson = encryptBackup(PLAINTEXT, PASSPHRASE, nodePrims);
  assert.deepEqual(decryptBackup(envelopeJson, '', nodePrims), {
    ok: false,
    error: 'wrong-passphrase',
  });
});
