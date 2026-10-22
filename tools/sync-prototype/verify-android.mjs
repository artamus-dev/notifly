import assert from "node:assert/strict";
import { createHash, createPublicKey, verify } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";
import { base64url } from "jose";

const directory = new URL("../../temp/sync-prototype/", import.meta.url);
const vectorText = await readFile(new URL("vectors.json", directory), "utf8");
const vector = JSON.parse(vectorText);
const result = JSON.parse(await readFile(new URL("android-result.json", directory), "utf8"));
for (const field of ["webCryptoSignatureVerified", "aesDecrypted", "tamperedRejected", "wrappedKeyDecrypted"]) {
  assert.equal(result[field], true, field);
}
const publicKey = createPublicKey({ key: Buffer.from(base64url.decode(result.publicSpki)), format: "der", type: "spki" });
assert.ok(verify("sha256", Buffer.from(vector.signingInput), publicKey, base64url.decode(result.signatureDer)));
const aes = await crypto.subtle.importKey("raw", base64url.decode(vector.key), "AES-GCM", false, ["decrypt"]);
const plaintext = await crypto.subtle.decrypt({ name: "AES-GCM", iv: base64url.decode(result.iv),
  additionalData: base64url.decode(vector.aad) }, aes, base64url.decode(result.ciphertext));
assert.equal(new TextDecoder().decode(plaintext), vector.plaintext);
const rsa = await crypto.subtle.importKey("pkcs8", base64url.decode(vector.wrappingPrivatePkcs8),
  { name: "RSA-OAEP", hash: "SHA-256" }, false, ["decrypt"]);
assert.deepEqual(new Uint8Array(await crypto.subtle.decrypt("RSA-OAEP", rsa, base64url.decode(result.wrappedKey))),
  base64url.decode(vector.key));
const summary = { outcome: "passed", vectorsSha256: createHash("sha256").update(vectorText).digest("hex"), measuredAt: new Date().toISOString(), api: result.api,
  signatureProvider: result.signatureProvider, cipherProvider: result.cipherProvider,
  passed: 7, failed: 0,
  checks: ["WebCrypto ES256 verified on Android", "AES-GCM decrypted on Android", "tamper rejected on Android",
    "RSA-OAEP SHA256/MGF1-SHA256 unwrapped on Android", "Android ECDSA verified in Node",
    "Android AES-GCM decrypted by WebCrypto", "Android RSA-OAEP decrypted by WebCrypto"],
  limitations: ["ephemeral JCA keys, not Android Keystore", "one emulator/API level", "no app installation or integration"],
};
await writeFile(new URL("android-summary.json", directory), JSON.stringify(summary, null, 2) + "\n");
console.log(JSON.stringify(summary, null, 2));
