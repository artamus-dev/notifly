// Opt-in hosted synthetic experiment. Never creates or changes a billing subscription.
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
const exec = promisify(execFile);
const root = fileURLToPath(new URL("./", import.meta.url));
const cli = fileURLToPath(new URL("node_modules/wrangler/bin/wrangler.js", import.meta.url));
const evidence = new URL("../../temp/sync-prototype/", import.meta.url);
const pointer = new URL("hosted-resources.json", evidence);
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function cloudflare() {
  const run = async args => (await exec(process.execPath, [cli, ...args], {
    cwd: root, timeout: 60000, windowsHide: true,
    env: { ...process.env, WRANGLER_SEND_METRICS: "false", CI: "true" },
    maxBuffer: 1024 * 1024,
  })).stdout;
  const identity = JSON.parse(await run(["whoami", "--json"]));
  if (identity.accounts?.length !== 1) throw new Error("A unique authenticated Cloudflare account is required");
  // Credentials remain only in process memory, never arguments, logs, or artifacts.
  const { token } = JSON.parse(await run(["auth", "token", "--json"]));
  const account = identity.accounts[0].id;
  const api = async (path, method = "GET", body) => {
    const response = await fetch(`https://api.cloudflare.com/client/v4${path}`, {
      method, headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }), signal: AbortSignal.timeout(30000),
    });
    const data = await response.json();
    if (!response.ok || data.success === false) {
      throw Object.assign(new Error(`Cloudflare API HTTP ${response.status}; codes ${(data.errors ?? []).map(e => e.code).join(",")}`), { status: response.status });
    }
    return data;
  };
  return { account, api, run };
}

export async function cleanup(cf, resource, save) {
  if (resource.account !== cf.account || !/^notifly-sync-spike-[a-f0-9]{16}$/.test(resource.name)) {
    throw new Error("Scratch-resource ownership does not match authenticated account");
  }
  const failures = [];
  const databasePending = resource.database || (resource.databaseCreationAttempted && !resource.databaseCreationRejected);
  if (resource.workerAttempted && !resource.workerDeleted) {
    try {
      await cf.api(`/accounts/${cf.account}/workers/scripts/${resource.name}`, "DELETE");
      resource.workerDeleted = true;
    } catch (error) {
      if (error.status === 404) resource.workerDeleted = true;
      else failures.push(error.message);
    }
    await save();
  }
  if (databasePending && !resource.databaseDeleted) {
    try {
      if (!resource.database) {
        const list = (await cf.api(`/accounts/${cf.account}/d1/database?name=${encodeURIComponent(resource.name)}&per_page=10000`)).result;
        const matches = list.filter(database => database.name === resource.name);
        if (matches.length !== 1 || typeof matches[0]?.uuid !== "string") {
          throw new Error(matches.length === 0
            ? "Unresolved scratch database creation; no exact name match was found"
            : "Multiple exact-name scratch databases found; refusing delete");
        }
        resource.database = matches[0].uuid;
        await save();
      }
      const info = (await cf.api(`/accounts/${cf.account}/d1/database/${resource.database}`)).result;
      if (info.name !== resource.name) throw new Error("Scratch database name mismatch; refusing delete");
      await cf.api(`/accounts/${cf.account}/d1/database/${resource.database}`, "DELETE");
      resource.databaseDeleted = true;
    } catch (error) {
      if (resource.database && error.status === 404) resource.databaseDeleted = true;
      else failures.push(error.message);
    }
    await save();
  }
  resource.cleaned = (!resource.workerAttempted || resource.workerDeleted) &&
    (!databasePending || resource.databaseDeleted === true);
  resource.cleanupErrors = failures;
  await save();
  if (failures.length) throw new Error(`Scratch cleanup incomplete: ${failures.join("; ")}`);
}

export async function createDatabase(cf, resource, save) {
  resource.databaseCreationAttempted = true;
  await save();
  try {
    const result = (await cf.api(`/accounts/${cf.account}/d1/database`, "POST", {
      name: resource.name, primary_location_hint: "apac",
    })).result;
    if (typeof result?.uuid !== "string" || !result.uuid) throw new Error("Cloudflare returned no scratch database UUID");
    resource.database = result.uuid;
    await save();
    return result.uuid;
  } catch (creationError) {
    if (creationError.status >= 400 && creationError.status < 500 && ![408, 429].includes(creationError.status)) {
      resource.databaseCreationRejected = true;
      await save();
      throw creationError;
    }
    try {
      const list = (await cf.api(`/accounts/${cf.account}/d1/database?name=${encodeURIComponent(resource.name)}&per_page=10000`)).result;
      const matches = list.filter(database => database.name === resource.name);
      if (matches.length !== 1 || typeof matches[0]?.uuid !== "string") {
        throw new Error(matches.length === 0
          ? "No exact-name scratch database was found"
          : "Multiple exact-name scratch databases were found");
      }
      resource.database = matches[0].uuid;
      await save();
      return resource.database;
    } catch (reconcileError) {
      resource.databaseResolutionError = reconcileError.message;
      await save();
      throw new Error(`Scratch database creation could not be resolved after ${creationError.message}: ${reconcileError.message}`);
    }
  }
}

export async function cleanupFailedSetup(cf, resource, save, setupError) {
  resource.setupError = setupError.message;
  try { await cleanup(cf, resource, save); }
  catch (cleanupError) {
    throw new AggregateError([setupError, cleanupError], `Scratch setup failed: ${setupError.message}; ${cleanupError.message}`);
  }
  throw setupError;
}

export async function finalizeHostedEvidence(cf, resource, save, persistAnalytics) {
  const errors = [];
  try { await cleanup(cf, resource, save); } catch (error) { errors.push(error); }
  try { await persistAnalytics(); } catch (error) { errors.push(error); }
  if (errors.length === 1) throw errors[0];
  if (errors.length > 1) throw new AggregateError(errors, errors.map(error => error.message).join("; "));
}

export async function createHostedHarness(vars) {
  const cf = await cloudflare();
  let previous;
  try { previous = JSON.parse(await readFile(pointer, "utf8")); } catch (error) { if (error.code !== "ENOENT") throw error; }
  if (previous && !previous.cleaned) throw new Error("Previous scratch resources need cleanup first: node hosted-harness.mjs --cleanup");
  const id = crypto.randomUUID().replaceAll("-", "").slice(0, 16);
  const directory = new URL(`hosted-${id}/`, evidence);
  await mkdir(directory, { recursive: true });
  const resource = { name: `notifly-sync-spike-${id}`, account: cf.account, createdAt: new Date().toISOString(),
    directory: fileURLToPath(directory), plan: "user-confirmed Workers Free/no billing", cleaned: false };
  const save = async () => {
    const text = JSON.stringify(resource, null, 2) + "\n";
    await writeFile(new URL("resources.json", directory), text);
    await writeFile(pointer, text);
  };
  await save();
  try {
    const subdomain = (await cf.api(`/accounts/${cf.account}/workers/subdomain`)).result.subdomain;
    if (!subdomain) throw new Error("No existing workers.dev subdomain; account setup is required");
    // Never overwrite an existing Worker, even if a generated name unexpectedly collides.
    try {
      await cf.api(`/accounts/${cf.account}/workers/scripts/${resource.name}`);
      throw new Error("Scratch Worker name already exists");
    } catch (error) { if (error.status !== 404) throw error; }
    resource.database = await createDatabase(cf, resource, save);
    const url = `https://${resource.name}.${subdomain}.workers.dev`;
    const config = { name: resource.name, account_id: cf.account,
      main: fileURLToPath(new URL("worker.mjs", import.meta.url)), compatibility_date: "2025-09-01",
      workers_dev: true, preview_urls: false,
      vars: { ...vars, HOSTED_FIXTURE: "synthetic-only", EXPECTED_HOST: new URL(url).hostname },
      d1_databases: [{ binding: "DB", database_name: resource.name, database_id: resource.database }],
    };
    const configPath = fileURLToPath(new URL("wrangler.jsonc", directory));
    await writeFile(configPath, JSON.stringify(config, null, 2) + "\n");
    resource.workerAttempted = true;
    await save();
    try { await cf.run(["deploy", "--config", configPath]); }
    catch (error) { throw new Error(`Scratch deployment failed: ${(error.stderr || error.stdout || error.message).slice(-1800)}`); }
    resource.deployed = true;
    await save();
    let ready = false;
    for (let i = 0; i < 10; i++) {
      try {
        const response = await fetch(`${url}/health`, { signal: AbortSignal.timeout(5000) });
        if (response.ok && (await response.json()).prototype === true) { ready = true; break; }
      } catch { }
      await sleep(1000);
    }
    if (!ready) throw new Error("Scratch Worker did not become ready within bounded retries");
    const query = async statements => (await cf.api(`/accounts/${cf.account}/d1/database/${resource.database}/query`, "POST", statements)).result;
    const prepare = sql => {
      let params = [];
      const statement = {
        bind(...values) { params = values; return statement; },
        all: async () => (await query({ sql, params }))[0],
        first: async () => (await statement.all()).results[0] ?? null,
        wire: () => ({ sql, params }),
      };
      return statement;
    };
    const DB = { prepare, batch: async statements => {
      const result = [];
      for (const statement of statements) result.push((await query(statement.wire()))[0]);
      return result;
    } };
    return {
      resourceName: resource.name, runDirectory: resource.directory,
      listen: async () => ({ url: new URL(url) }),
      getWorker: () => ({ getEnv: async () => ({ DB }) }),
      fetch: async (path, init) => {
        if (!path.startsWith("/") || path.startsWith("//")) throw new Error("Only scratch-relative paths are allowed");
        return fetch(url + path, { ...init, redirect: "error", signal: AbortSignal.timeout(20000) });
      },
      close: async () => {
        try {
          const response = await cf.api("/graphql", "POST", {
            query: `query GetWorkersAnalytics($accountTag: string, $datetimeStart: string, $datetimeEnd: string, $scriptName: string) {
              viewer { accounts(filter: {accountTag: $accountTag}) {
                workersInvocationsAdaptive(limit:100, filter:{scriptName:$scriptName,datetime_geq:$datetimeStart,datetime_leq:$datetimeEnd}) {
                  sum {requests errors subrequests} quantiles {cpuTimeP50 cpuTimeP99} dimensions {datetime status}
                }
              }} }`,
            variables: { accountTag: cf.account, datetimeStart: resource.createdAt,
              datetimeEnd: new Date().toISOString(), scriptName: resource.name },
          });
          resource.analytics = response.errors ? { unavailable: response.errors.map(e => e.message) } : response.data;
        } catch (error) { resource.analytics = { unavailable: error.message }; }
        finally {
          await finalizeHostedEvidence(cf, resource, save, () =>
            writeFile(new URL("hosted-analytics.json", evidence), JSON.stringify(resource.analytics, null, 2) + "\n"));
        }
      },
    };
  } catch (error) {
    await cleanupFailedSetup(cf, resource, save, error);
  }
}

if (process.argv.includes("--cleanup")) {
  const cf = await cloudflare();
  const resource = JSON.parse(await readFile(pointer, "utf8"));
  const save = async () => {
    const text = JSON.stringify(resource, null, 2) + "\n";
    await writeFile(pointer, text);
    await writeFile(new URL("resources.json", new URL(`file:///${resource.directory.replaceAll("\\", "/")}/`)), text);
  };
  await cleanup(cf, resource, save);
  console.log("Only the recorded synthetic Worker/database were cleaned.");
}
