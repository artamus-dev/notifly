import assert from "node:assert/strict";
import { test } from "node:test";
import { cleanup, createDatabase, cleanupFailedSetup, finalizeHostedEvidence } from "./hosted-harness.mjs";

const account = "test-account";
const name = "notifly-sync-spike-0123456789abcdef";
const uuid = "12345678-1234-1234-1234-123456789abc";
const resource = () => ({ account, name, databaseCreationAttempted: false, cleaned: false });

function fakeCloudflare({ list, post, get, remove } = {}) {
  const calls = [];
  return {
    calls,
    client: {
      account,
      async api(path, method = "GET", body) {
        calls.push({ path, method, body });
        if (method === "POST") return post ? post(path, body) : { result: { uuid } };
        if (path.includes("/d1/database?")) return list ? list(path) : { result: [] };
        if (method === "DELETE") return remove ? remove(path) : { result: {} };
        return get ? get(path) : { result: { name } };
      },
    },
  };
}

const saveNoop = async () => {};

test("lost create response recovers exactly one database after persisting intent", async () => {
  const target = resource();
  let intentWasSavedBeforePost = false;
  const { client, calls } = fakeCloudflare({
    post: () => { intentWasSavedBeforePost = target.databaseCreationAttempted; throw new Error("connection reset"); },
    list: () => ({ result: [{ name, uuid }] }),
  });

  assert.equal(await createDatabase(client, target, saveNoop), uuid);
  assert.equal(intentWasSavedBeforePost, true);
  assert.equal(target.database, uuid);
  assert.equal(calls.filter(call => call.method === "POST").length, 1);
  assert.ok(calls.some(call => call.path.includes("?name=")));
});

test("resumed cleanup recovers the UUID and deletes the unique matching database", async () => {
  const target = { ...resource(), databaseCreationAttempted: true };
  const { client, calls } = fakeCloudflare({ list: () => ({ result: [{ name, uuid }] }) });

  await cleanup(client, target, saveNoop);
  assert.equal(target.database, uuid);
  assert.equal(target.databaseDeleted, true);
  assert.equal(target.cleaned, true);
  assert.ok(calls.some(call => call.method === "DELETE" && call.path.endsWith(`/${uuid}`)));
});

test("ambiguous exact-name matches retain the unresolved record and never delete", async () => {
  const target = { ...resource(), databaseCreationAttempted: true };
  const { client, calls } = fakeCloudflare({ list: () => ({ result: [
    { name, uuid }, { name, uuid: "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa" },
  ] }) });

  await assert.rejects(cleanup(client, target, saveNoop), /cleanup incomplete/);
  assert.equal(target.cleaned, false);
  assert.equal(target.databaseDeleted, undefined);
  assert.equal(calls.some(call => call.method === "DELETE"), false);
});

test("no match after an unresolved creation keeps cleanup blocked", async () => {
  const target = { ...resource(), databaseCreationAttempted: true };
  const { client, calls } = fakeCloudflare({ list: () => ({ result: [] }) });

  await assert.rejects(cleanup(client, target, saveNoop), /cleanup incomplete/);
  assert.equal(target.cleaned, false);
  assert.equal(calls.some(call => call.method === "DELETE"), false);
});

test("lookup failure leaves cleanup incomplete", async () => {
  const target = { ...resource(), databaseCreationAttempted: true };
  const { client } = fakeCloudflare({ list: () => { throw new Error("lookup unavailable"); } });

  await assert.rejects(cleanup(client, target, saveNoop), /cleanup incomplete/);
  assert.equal(target.cleaned, false);
  assert.match(target.cleanupErrors[0], /lookup unavailable/);
});

test("delete failure retains the database UUID for resumed cleanup", async () => {
  const target = { ...resource(), databaseCreationAttempted: true, database: uuid };
  const { client } = fakeCloudflare({ remove: () => { throw new Error("delete denied"); } });

  await assert.rejects(cleanup(client, target, saveNoop), /cleanup incomplete/);
  assert.equal(target.databaseDeleted, undefined);
  assert.equal(target.cleaned, false);
  assert.equal(target.database, uuid);
});

test("a missing lookup endpoint does not prove the unknown database was deleted", async () => {
  const target = { ...resource(), databaseCreationAttempted: true };
  const { client } = fakeCloudflare({ list: () => { throw Object.assign(new Error("lookup missing"), { status: 404 }); } });
  await assert.rejects(cleanup(client, target, saveNoop), /cleanup incomplete/);
  assert.equal(target.cleaned, false);
  assert.equal(target.databaseDeleted, undefined);
});

test("a known database that is already gone completes resumed cleanup", async () => {
  const target = { ...resource(), databaseCreationAttempted: true, database: uuid };
  const { client } = fakeCloudflare({ get: () => { throw Object.assign(new Error("database missing"), { status: 404 }); } });
  await cleanup(client, target, saveNoop);
  assert.equal(target.cleaned, true);
  assert.equal(target.databaseDeleted, true);
});

test("failed setup preserves both the setup error and cleanup error", async () => {
  const target = { ...resource(), database: uuid };
  const setupError = new Error("deployment failed");
  const { client } = fakeCloudflare({ remove: () => { throw new Error("delete denied"); } });
  await assert.rejects(cleanupFailedSetup(client, target, saveNoop, setupError), error => {
    assert.ok(error instanceof AggregateError);
    assert.equal(error.errors[0], setupError);
    assert.match(error.errors[1].message, /delete denied/);
    assert.match(error.message, /deployment failed.*delete denied/);
    return true;
  });
  assert.equal(target.setupError, setupError.message);
  assert.equal(target.cleaned, false);
});

test("successful cleanup rethrows the original setup error", async () => {
  const setupError = new Error("setup failed");
  const { client } = fakeCloudflare();
  await assert.rejects(cleanupFailedSetup(client, resource(), saveNoop, setupError), error => error === setupError);
});

test("analytics are persisted even when closing cleanup fails", async () => {
  const target = { ...resource(), database: uuid };
  const { client } = fakeCloudflare({ remove: () => { throw new Error("delete denied"); } });
  let persisted = false;
  await assert.rejects(finalizeHostedEvidence(client, target, saveNoop, async () => { persisted = true; }), /delete denied/);
  assert.equal(persisted, true);
  assert.equal(target.cleaned, false);
});

test("closing reports both cleanup and analytics persistence failures", async () => {
  const target = { ...resource(), database: uuid };
  const { client } = fakeCloudflare({ remove: () => { throw new Error("delete denied"); } });
  await assert.rejects(finalizeHostedEvidence(client, target, saveNoop, async () => { throw new Error("disk full"); }), error => {
    assert.ok(error instanceof AggregateError);
    assert.equal(error.errors.length, 2);
    assert.match(error.message, /delete denied.*disk full/);
    return true;
  });
});

test("definitive creation rejections never reconcile or delete a database", async () => {
  for (const status of [400, 401, 403, 404, 409, 422]) {
    const target = resource();
    const rejection = Object.assign(new Error("creation rejected"), { status });
    const { client, calls } = fakeCloudflare({ post: () => { throw rejection; } });
    let savedRejection = false;
    const save = async () => { savedRejection ||= target.databaseCreationRejected === true; };
    await assert.rejects(createDatabase(client, target, save), error => error === rejection);
    assert.equal(savedRejection, true);
    await cleanup(client, target, save);
    assert.equal(target.cleaned, true);
    assert.deepEqual(calls.map(call => call.method), ["POST"]);
    assert.equal(target.database, undefined);
  }
});

test("uncertain creation responses still reconcile and retain cleanup responsibility", async () => {
  for (const status of [undefined, 408, 429, 500, 503]) {
    const target = resource();
    const { client } = fakeCloudflare({
      post: () => { throw Object.assign(new Error("outcome uncertain"), { status }); },
      list: () => ({ result: [{ name, uuid }] }),
    });
    assert.equal(await createDatabase(client, target, saveNoop), uuid);
    assert.equal(target.databaseCreationRejected, undefined);
    assert.equal(target.cleaned, false);
    await cleanup(client, target, saveNoop);
    assert.equal(target.cleaned, true);
    assert.equal(target.databaseDeleted, true);
  }
});
