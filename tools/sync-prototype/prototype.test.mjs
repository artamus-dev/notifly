// Real cryptographic operations and local workerd/D1; all identities/data are fixtures.
import assert from "node:assert/strict";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { test } from "node:test";
import { performance } from "node:perf_hooks";
import {
  base64url, calculateJwkThumbprint, CompactSign, exportJWK, generateKeyPair, SignJWT,
} from "jose";
import { createTestHarness } from "wrangler";
import { createHostedHarness } from "./hosted-harness.mjs";

process.env.WRANGLER_SEND_METRICS = "false";
process.env.NODE_ENV = "test";
const hosted = process.env.NOTIFLY_SYNC_HOSTED === "1";
const root = fileURLToPath(new URL("./", import.meta.url));
const evidence = new URL("../../temp/sync-prototype/", import.meta.url);
const encoder = new TextEncoder();
const decoder = new TextDecoder();
const owner = "[TEST]-owner";
const encodeBytes = buffer => base64url.encode(new Uint8Array(buffer));
const sha = async text => encodeBytes(await crypto.subtle.digest("SHA-256", encoder.encode(text)));
const aad = (operationId, epoch) => encoder.encode(JSON.stringify({ owner, operationId, epoch }));

async function device() {
  const keys = await generateKeyPair("ES256", { extractable: true });
  const publicJwk = await exportJWK(keys.publicKey);
  return { ...keys, publicJwk, id: await calculateJwkThumbprint(publicJwk) };
}

async function encrypt(key, value, operationId = crypto.randomUUID(), epoch = 1) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ciphertext = await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: aad(operationId, epoch) },
    key, encoder.encode(JSON.stringify(value)));
  return { operationId, envelope: { epoch, iv: base64url.encode(iv), ciphertext: encodeBytes(ciphertext) } };
}

async function decrypt(key, change) {
  const { operationId, envelope: { epoch, iv, ciphertext } } = change;
  const plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv: base64url.decode(iv),
    additionalData: aad(operationId, epoch) }, key, base64url.decode(ciphertext));
  return JSON.parse(decoder.decode(plain));
}

test("synthetic encrypted sync feasibility", { timeout: hosted ? 240000 : 120000 }, async t => {
  const results = [];
  let completed = false;
  const check = (name, fn) => t.test(name, async () => {
    try { await fn(); results.push({ name, passed: true }); }
    catch (error) { results.push({ name, passed: false }); throw error; }
  });
  await mkdir(evidence, { recursive: true });
  const identity = await generateKeyPair("RS256", { extractable: true });
  const fixtureJwk = { ...await exportJWK(identity.publicKey), kid: "test-only", alg: "RS256", use: "sig" };
  const token = (claims = {}) => new SignJWT({ sub: owner, ...claims })
    .setProtectedHeader({ alg: "RS256", kid: "test-only" })
    .setIssuedAt().setIssuer(claims.iss ?? "https://accounts.google.com")
    .setAudience(claims.aud ?? "notifly-local-prototype")
    .setExpirationTime(claims.exp ?? "1h").sign(identity.privateKey);
  const jwt = await token();
  const phone = await device();
  const tablet = await device();
  const stranger = await device();
  const vars = { FIXTURE_JWKS: JSON.stringify({ keys: [fixtureJwk] }) };
  const server = hosted ? await createHostedHarness(vars)
    : createTestHarness({ root, workers: [{ configPath: "wrangler.jsonc", vars }] });
  const started = performance.now();
  t.after(async () => {
    let closed = false;
    try { await server.close(); closed = true; }
    finally {
      await writeFile(new URL(hosted ? "hosted-results.json" : "local-results.json", evidence), JSON.stringify({
        node: process.version, resourceName: server.resourceName, measuredAt: new Date().toISOString(), syntheticOnly: true,
        runtime: hosted ? "hosted Cloudflare Worker and D1" : "local workerd and D1", outcome: closed && completed && results.every(r => r.passed) ? "passed" : "failed or incomplete", results,
        passed: results.filter(r => r.passed).length, failed: results.filter(r => !r.passed).length,
        wallTimeMs: Math.round(performance.now() - started),
        unverified: ["real Google sign-in/JWKS rotation", "representative cold/warm free-tier CPU and quota suitability", "Android Keystore",
          "QR UI", "recovery protocol", "malicious-server resistance", "app integration"],
      }, null, 2) + "\n");
      if (hosted) await writeFile(`${server.runDirectory}/results.json`, await readFile(new URL("hosted-results.json", evidence)));
    }
  });
  await server.listen();
  const { DB } = await server.getWorker().getEnv();
  const schema = (await readFile(new URL("schema.sql", import.meta.url), "utf8"))
    .replace(/^--.*$/gm, "").split(";").filter(sql => sql.trim());
  await DB.batch(schema.map(sql => DB.prepare(sql)));

  async function signed(client, method, path, value, options = {}) {
    const body = value === undefined ? "" : JSON.stringify(value);
    const proof = { owner: options.owner ?? owner, method, path, bodyHash: await sha(body),
      nonce: crypto.randomUUID(), time: Date.now(), ...options.proof };
    const signature = await new CompactSign(encoder.encode(JSON.stringify(proof)))
      .setProtectedHeader({ alg: "ES256" }).sign(client.privateKey);
    return { method, headers: { Authorization: `Bearer ${options.token ?? jwt}`,
      "X-Device-Id": options.deviceId ?? client.id, "X-Device-Proof": signature },
      ...(body ? { body } : {}) };
  }
  async function call(client, method, path, value, status = 200, options) {
    const response = await server.fetch(path, await signed(client, method, path, value, options));
    const result = await response.json();
    assert.equal(response.status, status, JSON.stringify(result));
    return result;
  }

  await check("fixture runtime rejects unintended use", async () => {
    if (hosted) assert.equal((await server.fetch("/changes")).status, 401);
    else assert.equal((await server.fetch("https://example.invalid/health")).status, 503);
  });
  await check("Google-shaped identity tokens require valid signature, issuer, audience, expiry and subject", async () => {
    for (const claims of [{ iss: "https://attacker.invalid" }, { aud: "wrong-app" }, { exp: 1 }, { sub: "" }]) {
      await call(phone, "POST", "/bootstrap", { publicJwk: phone.publicJwk }, 401, { token: await token(claims) });
    }
    const altered = jwt.split(".");
    altered[1] = base64url.encode(JSON.stringify({ sub: owner, aud: "notifly-local-prototype" }));
    await call(phone, "POST", "/bootstrap", { publicJwk: phone.publicJwk }, 401, { token: altered.join(".") });
  });
  await check("first device proves key possession; account cannot bootstrap twice", async () => {
    await call(phone, "POST", "/bootstrap", { publicJwk: phone.publicJwk }, 201);
    await call(stranger, "POST", "/bootstrap", { publicJwk: stranger.publicJwk }, 409);
  });
  await check("same-user sign-in and spoofed device ID do not approve a device", async () => {
    await call(tablet, "GET", "/changes", undefined, 403);
    await call(stranger, "GET", "/changes", undefined, 403, { deviceId: phone.id });
  });
  const key = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, true, ["encrypt", "decrypt"]);
  let tabletKey;
  let wrappingFixture;
  await check("approved-device enrollment transports an RSA-OAEP wrapped content key", async () => {
    const wrapping = await crypto.subtle.generateKey({ name: "RSA-OAEP", modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" }, true, ["wrapKey", "unwrapKey"]);
    const wrappedKey = encodeBytes(await crypto.subtle.wrapKey("raw", key, wrapping.publicKey, "RSA-OAEP"));
    await call(phone, "POST", "/devices", { publicJwk: tablet.publicJwk, wrappedKey }, 201);
    const rows = await call(tablet, "GET", "/devices");
    const row = rows.find(row => row.id === tablet.id);
    tabletKey = await crypto.subtle.unwrapKey("raw", base64url.decode(row.wrapped_key), wrapping.privateKey,
      "RSA-OAEP", "AES-GCM", false, ["encrypt", "decrypt"]);
    wrappingFixture = {
      wrappingPrivatePkcs8: encodeBytes(await crypto.subtle.exportKey("pkcs8", wrapping.privateKey)),
      wrappingPublicSpki: encodeBytes(await crypto.subtle.exportKey("spki", wrapping.publicKey)), wrappedKey,
    };
  });
  await check("proof binds owner, method, path, exact body and freshness", async () => {
    for (const proof of [{ owner: "another-user" }, { method: "DELETE" }, { path: "/devices" },
      { bodyHash: "bad" }, { time: Date.now() - 600000 }, { time: Date.now() + 600000 }]) {
      await call(phone, "GET", "/changes", undefined, 403, { proof });
    }
    const options = await signed(phone, "POST", "/revoke", { device: stranger.id });
    options.body = JSON.stringify({ device: tablet.id });
    assert.equal((await server.fetch("/revoke", options)).status, 403);
  });
  await check("a signature replay is rejected", async () => {
    const options = await signed(phone, "GET", "/devices");
    assert.equal((await server.fetch("/devices", options)).status, 200);
    assert.equal((await server.fetch("/devices", options)).status, 409);
  });
  const value = { recordId: crypto.randomUUID(), parent: null, status: "CONFIRMED",
    amountMinor: "9007199254740993", currency: "PHP", notes: "[TEST] private financial note" };
  const first = await encrypt(key, value);
  let ack;
  await check("encrypted round trip preserves exact minor units above Number safe range", async () => {
    ack = await call(phone, "POST", "/changes", first);
    const rows = await call(tablet, "GET", "/changes?after=0");
    const received = { operationId: rows[0].operation_id, envelope: JSON.parse(rows[0].envelope) };
    assert.deepEqual(await decrypt(tabletKey, received), value);
    const stored = JSON.stringify(await DB.prepare("SELECT * FROM changes").all());
    for (const secret of [value.notes, value.amountMinor, value.recordId, "CONFIRMED"]) assert.ok(!stored.includes(secret));
  });
  await check("lost-ack retry with fresh proof yields the same operation acknowledgment", async () => {
    assert.deepEqual(await call(phone, "POST", "/changes", first), ack);
    assert.equal((await DB.prepare("SELECT COUNT(*) AS n FROM changes").first()).n, 1);
  });
  await check("concurrent operation retries add one row; reused IDs cannot overwrite content", async () => {
    const retry = await encrypt(key, { ...value, recordId: crypto.randomUUID() });
    const acks = await Promise.all(Array.from({ length: 5 }, () => call(phone, "POST", "/changes", retry)));
    assert.ok(acks.every(item => item.sequence === acks[0].sequence));
    await call(phone, "POST", "/changes", { ...retry, envelope: first.envelope }, 409);
    assert.equal((await DB.prepare("SELECT COUNT(*) AS n FROM changes").first()).n, 2);
  });
  await check("concurrent record versions are retained instead of last-write-wins", async () => {
    const versions = await Promise.all([encrypt(key, { ...value, parent: first.operationId, amountMinor: "50000" }),
      encrypt(tabletKey, { ...value, parent: first.operationId, amountMinor: "60000" })]);
    await Promise.all([call(phone, "POST", "/changes", versions[0]), call(tablet, "POST", "/changes", versions[1])]);
    const rows = await call(phone, "GET", `/changes?after=${ack.sequence}`);
    const decoded = await Promise.all(rows.map(row => decrypt(key, { operationId: row.operation_id, envelope: JSON.parse(row.envelope) })));
    assert.equal(decoded.filter(row => row.recordId === value.recordId && row.parent === first.operationId).length, 2);
  });
  await check("AES-GCM rejects modified content and swapped operation context", async () => {
    const bytes = base64url.decode(first.envelope.ciphertext);
    bytes[0] ^= 1;
    await assert.rejects(decrypt(key, { ...first, envelope: { ...first.envelope, ciphertext: base64url.encode(bytes) } }));
    await assert.rejects(decrypt(key, { ...first, operationId: crypto.randomUUID() }));
  });
  await check("plain fields and invalid cursors are rejected", async () => {
    await call(phone, "POST", "/changes", { ...first, notes: value.notes }, 400);
    await call(phone, "GET", "/changes?after=-1", undefined, 400);
    await call(phone, "GET", "/changes?after=9007199254740993", undefined, 400);
  });
  await check("another identity has an isolated ledger", async () => {
    const otherToken = await token({ sub: "[TEST]-other-owner" });
    const options = { token: otherToken, owner: "[TEST]-other-owner" };
    await call(phone, "GET", "/changes", undefined, 403, options);
    await call(phone, "POST", "/bootstrap", { publicJwk: phone.publicJwk }, 201, options);
    assert.deepEqual(await call(phone, "GET", "/changes", undefined, 200, options), []);
  });
  await check("revocation rejects reads, writes, and old proofs; active device continues", async () => {
    const oldProof = await signed(tablet, "GET", "/changes");
    await call(phone, "POST", "/revoke", { device: tablet.id });
    await call(tablet, "GET", "/changes", undefined, 403);
    await call(tablet, "POST", "/changes", await encrypt(tabletKey, value), 403);
    assert.equal((await server.fetch("/changes", oldProof)).status, 403);
    assert.ok((await call(phone, "GET", "/changes")).length > 0);
    assert.deepEqual(await decrypt(tabletKey, first), value); // Revocation cannot erase old copies.
  });
  await check("client-side key rotation prevents the old key reading future content", async () => {
    const nextKey = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, true, ["encrypt", "decrypt"]);
    const next = await encrypt(nextKey, { ...value, amountMinor: "70000" }, crypto.randomUUID(), 2);
    await call(phone, "POST", "/changes", next);
    await assert.rejects(decrypt(tabletKey, next));
    assert.equal((await decrypt(nextKey, next)).amountMinor, "70000");
  });
  await check("emit synthetic vectors for Android provider interoperability", async () => {
    const signingInput = "[TEST] Android and Worker signing interoperability";
    const signature = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, phone.privateKey, encoder.encode(signingInput));
    await writeFile(new URL(hosted ? "hosted-vectors.json" : "vectors.json", evidence), JSON.stringify({
      publicSpki: encodeBytes(await crypto.subtle.exportKey("spki", phone.publicKey)),
      signingInput, signature: encodeBytes(signature),
      key: encodeBytes(await crypto.subtle.exportKey("raw", key)),
      iv: first.envelope.iv, ciphertext: first.envelope.ciphertext,
      aad: base64url.encode(aad(first.operationId, 1)), plaintext: JSON.stringify(value),
      ...wrappingFixture,
    }, null, 2) + "\n");
  });
  await check("measure end-to-end latency without claiming Worker CPU", async () => {
    const samples = [];
    for (let i = 0; i < 30; i++) {
      const before = performance.now();
      await call(phone, "GET", "/changes?after=0");
      samples.push(performance.now() - before);
    }
    samples.sort((a, b) => a - b);
    await writeFile(new URL(hosted ? "hosted-latency.json" : "local-latency.json", evidence), JSON.stringify({
      samples: samples.length, medianMs: samples[15], p95Ms: samples[28],
      meaning: `${hosted ? "hosted" : "local"} end-to-end latency including client proof generation, not Worker CPU`,
    }, null, 2) + "\n");
  });
  completed = true;
});
