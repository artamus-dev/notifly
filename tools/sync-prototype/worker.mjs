// SYNTHETIC PROTOTYPE. Hosted tests require an explicit, temporary fixture config.
import {
  base64url, calculateJwkThumbprint, compactVerify, createLocalJWKSet,
  importJWK, jwtVerify,
} from "jose";

const encoder = new TextEncoder();
const decoder = new TextDecoder("utf-8", { fatal: true });
const fail = (status, message) => { throw Object.assign(new Error(message), { status }); };
const json = (value, status = 200) => Response.json(value, {
  status, headers: { "Cache-Control": "no-store" },
});
const uuid = value => typeof value === "string" && /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(value);
const encoded = value => typeof value === "string" && /^[A-Za-z0-9_-]+$/.test(value);
const only = (value, keys) => value && !Array.isArray(value)
  && Object.keys(value).sort().join() === keys.slice().sort().join();
const digest = async value => base64url.encode(new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(value))));

function publicKey(value) {
  if (!only(value, ["kty", "crv", "x", "y"]) || value.kty !== "EC"
      || value.crv !== "P-256" || !encoded(value.x) || !encoded(value.y)) fail(400, "public key required");
  return value;
}

async function handle(request, env) {
  const url = new URL(request.url);
  const local = ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname);
  const hosted = env.HOSTED_FIXTURE === "synthetic-only" && env.EXPECTED_HOST === url.hostname;
  if ((!local && !hosted) || !env.FIXTURE_JWKS) {
    return json({ error: "local synthetic prototype only" }, 503);
  }
  if (url.pathname === "/health" && request.method === "GET") return json({ prototype: true });
  const raw = await request.text();
  if (encoder.encode(raw).length > 65536) fail(413, "request too large");
  let body;
  try { body = raw ? JSON.parse(raw) : {}; } catch { fail(400, "invalid JSON"); }

  let owner;
  try {
    const token = request.headers.get("Authorization")?.match(/^Bearer (\S+)$/)?.[1];
    const { payload } = await jwtVerify(token, createLocalJWKSet(JSON.parse(env.FIXTURE_JWKS)), {
      algorithms: ["RS256"], issuer: ["https://accounts.google.com", "accounts.google.com"],
      audience: "notifly-local-prototype", requiredClaims: ["sub", "exp", "iat"],
    });
    if (typeof payload.sub !== "string" || !payload.sub.startsWith("[TEST]-") || payload.sub.length > 128) fail(401, "identity required");
    owner = payload.sub;
  } catch { fail(401, "invalid identity token"); }

  const db = env.DB;
  const bootstrap = request.method === "POST" && url.pathname === "/bootstrap";
  let key;
  const device = request.headers.get("X-Device-Id");
  if (bootstrap) key = publicKey(body.publicJwk);
  else {
    const row = await db.prepare("SELECT public_jwk FROM devices WHERE owner=? AND id=? AND revoked=0")
      .bind(owner, device ?? "").first();
    if (!row) fail(403, "device not approved");
    key = JSON.parse(row.public_jwk);
  }
  if (await calculateJwkThumbprint(key) !== device) fail(403, "device key mismatch");
  let proof;
  try {
    const verified = await compactVerify(request.headers.get("X-Device-Proof"), await importJWK(key, "ES256"), {
      algorithms: ["ES256"],
    });
    proof = JSON.parse(decoder.decode(verified.payload));
  } catch { fail(403, "invalid device proof"); }
  if (proof.owner !== owner || proof.method !== request.method || proof.path !== url.pathname + url.search
      || proof.bodyHash !== await digest(raw) || !uuid(proof.nonce) || !Number.isSafeInteger(proof.time)
      || Math.abs(Date.now() - proof.time) > 300000) fail(403, "request proof mismatch or expired");

  // shortcut: nonce history is unbounded; add retention before persistent use.
  const seen = await db.prepare("SELECT 1 FROM requests WHERE owner=? AND device=? AND nonce=?")
    .bind(owner, device, proof.nonce).first();
  if (seen) fail(409, "replayed request; retry operation with fresh proof");
  const active = "EXISTS (SELECT 1 FROM devices WHERE owner=? AND id=? AND revoked=0)";
  const nonce = db.prepare(`INSERT INTO requests SELECT ?,?,? WHERE ${active}`)
    .bind(owner, device, proof.nonce, owner, device);
  // Every write rechecks device status in the same atomic D1 batch as the mutation.
  const commit = async statements => {
    let results;
    try { results = await db.batch([...statements, nonce]); }
    catch (error) {
      if (String(error).includes("UNIQUE constraint")) fail(409, "duplicate request or enrollment");
      throw error;
    }
    if (!results.at(-1).meta.changes) fail(403, "device revoked during request");
    return results;
  };

  if (bootstrap) {
    if (!only(body, ["publicJwk"])) fail(400, "invalid bootstrap");
    await commit([
      db.prepare("INSERT INTO accounts VALUES (?,?)").bind(owner, device),
      db.prepare("INSERT INTO devices (owner,id,public_jwk,wrapped_key) VALUES (?,?,?,?)")
        .bind(owner, device, JSON.stringify(key), ""),
    ]);
    return json({ device }, 201);
  }
  if (request.method === "POST" && url.pathname === "/devices") {
    if (!only(body, ["publicJwk", "wrappedKey"]) || !encoded(body.wrappedKey)
        || body.wrappedKey.length > 4096) fail(400, "invalid device enrollment");
    const nextKey = publicKey(body.publicJwk);
    const next = await calculateJwkThumbprint(nextKey);
    await importJWK(nextKey, "ES256");
    await commit([db.prepare(`INSERT INTO devices (owner,id,public_jwk,wrapped_key)
      SELECT ?,?,?,? WHERE ${active}`)
      .bind(owner, next, JSON.stringify(nextKey), body.wrappedKey, owner, device)]);
    return json({ device: next }, 201);
  }
  if (request.method === "POST" && url.pathname === "/revoke") {
    if (!only(body, ["device"]) || !encoded(body.device) || body.device === device) fail(400, "invalid revocation target");
    await commit([db.prepare(`UPDATE devices SET revoked=1 WHERE owner=? AND id=? AND ${active}`)
      .bind(owner, body.device, owner, device)]);
    return json({ revoked: body.device });
  }
  if (request.method === "GET" && url.pathname === "/devices" && !url.search) {
    await commit([]);
    const { results } = await db.prepare("SELECT id,public_jwk,wrapped_key FROM devices WHERE owner=? AND revoked=0")
      .bind(owner).all();
    return json(results);
  }
  if (request.method === "POST" && url.pathname === "/changes") {
    const envelope = body.envelope;
    if (!only(body, ["operationId", "envelope"]) || !uuid(body.operationId)
        || !only(envelope, ["epoch", "iv", "ciphertext"]) || !Number.isSafeInteger(envelope.epoch)
        || envelope.epoch < 1 || !encoded(envelope.iv) || base64url.decode(envelope.iv).length !== 12
        || !encoded(envelope.ciphertext) || base64url.decode(envelope.ciphertext).length < 16) {
      fail(400, "opaque encrypted envelope required");
    }
    const hash = await digest(JSON.stringify(envelope));
    const result = await commit([
      db.prepare(`INSERT INTO changes (owner,operation_id,digest,envelope)
        SELECT ?,?,?,? WHERE ${active} ON CONFLICT(owner,operation_id) DO NOTHING`)
        .bind(owner, body.operationId, hash, JSON.stringify(envelope), owner, device),
      db.prepare("SELECT sequence,digest FROM changes WHERE owner=? AND operation_id=?")
        .bind(owner, body.operationId),
    ]);
    const stored = result[1].results[0];
    if (!stored || stored.digest !== hash) fail(409, "operation ID reused with different content");
    return json({ operationId: body.operationId, sequence: stored.sequence });
  }
  if (request.method === "GET" && url.pathname === "/changes") {
    const after = url.searchParams.get("after") ?? "0";
    if (!/^\d+$/.test(after) || !Number.isSafeInteger(Number(after))) fail(400, "invalid cursor");
    await commit([]);
    const { results } = await db.prepare("SELECT sequence,operation_id,envelope FROM changes WHERE owner=? AND sequence>? ORDER BY sequence LIMIT 100")
      .bind(owner, Number(after)).all();
    return json(results);
  }
  fail(404, "unknown prototype operation");
}

export default {
  async fetch(request, env) {
    try { return await handle(request, env); }
    catch (error) {
      // Do not log tokens, proofs, envelopes, or captured financial data.
      return json({ error: error.status ? error.message : "prototype internal failure" }, error.status ?? 500);
    }
  },
};
