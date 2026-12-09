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
  const bytes = Buffer.from(b64, 'base64');
  bytes[0] ^= 0xff;
  return bytes.toString('base64');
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
  assert.equal(env.iterations, 210000);
  assert.equal(Buffer.from(env.salt, 'base64').length, 16);
  assert.equal(Buffer.from(env.iv, 'base64').length, 12);
  assert.equal(Buffer.from(env.tag, 'base64').length, 16);
  assert.ok(Buffer.from(env.data, 'base64').length > 0);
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
      env.iv = Buffer.from('short').toString('base64');
    },
    (env) => {
      env.tag = Buffer.alloc(8).toString('base64');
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
