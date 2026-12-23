import assert from "node:assert/strict";
import { test } from "node:test";
import worker from "./worker.mjs";

export const requestId = "123456781234423482341234567890ab";
export const feedbackId = "OP-" + requestId.toUpperCase();
export const report = {
    schemaVersion: 1,
    appVersion: "2.4.2",
    appVersionCode: 29,
    manufacturer: "Xiaomi",
    model: "小米 15",
    rom: "OS4.0.5.0.XOCCNXM",
    androidSdk: 37,
    hyperOsMajor: 4,
    frameworkVersion: "1.10.2",
    frameworkApi: 101,
    bluetoothResponsive: true,
    components: [
        {
            packageName: "com.android.bluetooth", version: "17", versionCode: 370000001, inScope: true,
            queryState: "replied", receipts: [{
                process: "main", runtimeState: "current", moduleVersion: "2.4.2", moduleVersionCode: 29,
                revision: "a".repeat(32), hookCounts: { a2dp: 2, leAudio: 4 }, observations: [],
            }],
        },
        ...["com.xiaomi.bluetooth", "com.milink.service", "com.android.settings"].map(packageName => ({
            packageName, version: null, versionCode: null, inScope: null, queryState: "no_reply", receipts: [],
        })),
    ],
};

function request(body = JSON.stringify(report), headers = {}) {
    return new Request("https://feedback.invalid/v1/reports", {
        method: "POST", body, duplex: "half",
        headers: { "Content-Type": "application/json", "X-Report-Id": requestId, ...headers },
    });
}

function storage() {
    const objects = new Map();
    return {
        objects,
        REPORTS: {
            async put(key, value, options) {
                assert.equal(options.onlyIf.get("If-None-Match"), "*");
                if (objects.has(key)) return null;
                objects.set(key, value);
                return { key };
            },
            async get(key) {
                if (!objects.has(key)) return null;
                return { text: async () => objects.get(key) };
            },
        },
        UPLOAD_LIMIT: { limit: async () => ({ success: true }) },
    };
}

test("stores the report under its number, and a repeated submission does not overwrite it", async () => {
    const env = storage();
    const [first, second] = await Promise.all([worker.fetch(request(), env), worker.fetch(request(), env)]);
    assert.deepEqual([first.status, second.status].sort(), [200, 201]);
    assert.deepEqual(await first.json(), { feedbackId });
    assert.deepEqual(await second.json(), { feedbackId });
    assert.equal(env.objects.size, 1);
    assert.deepEqual(JSON.parse(env.objects.get(feedbackId + ".json")), report);
    const different = await worker.fetch(request(JSON.stringify({ ...report, androidSdk: 36 })), env);
    assert.equal(different.status, 409);
    assert.deepEqual(JSON.parse(env.objects.get(feedbackId + ".json")), report);
});

test("exposes no report listing or download", async () => {
    const env = storage();
    await worker.fetch(request(), env);
    for (const path of ["/", "/v1/reports", "/v1/reports/" + feedbackId, "/" + feedbackId + ".json"]) {
        const response = await worker.fetch(new Request("https://feedback.invalid" + path), env);
        assert.ok([404, 405].includes(response.status));
        assert.ok(!(await response.text()).includes(report.rom));
    }
});

test("rejects unexpected fields, malformed versions, and MAC-like strings", async () => {
    const env = storage();
    for (const changed of [
        { schemaVersion: 2 }, { logcat: "private" }, { model: "AA:BB:CC:DD:EE:FF" },
        { model: "AA-BB-CC-DD-EE-FF" }, { model: "AABBCCDDEEFF" }, { appVersion: "2.4.2\n" },
        { components: report.components.map(component => ({ ...component, rawHooks: "private" })) },
    ]) {
        assert.equal((await worker.fetch(request(JSON.stringify({ ...report, ...changed })), env)).status, 422);
    }
    assert.equal(env.objects.size, 0);
});

const diagnostic = {
    source: "moe.chenxy.oppopods", process: "main", event: {
        kind: "app_crash", at: 1798000000000, operation: "process", versionCode: 30,
        exception: "java.lang.IllegalStateException", cause: "java.io.IOException",
        frames: [{ owner: "a.b", method: "<init>", line: 42 }], command: null, status: null,
    },
};
const reportV2 = { ...report, schemaVersion: 2, appVersion: "2.4.3", appVersionCode: 30, diagnostics: [diagnostic] };

test("archives structured diagnostics with the same receipt and immutable retry semantics", async () => {
    const env = storage();
    for (const expected of [201, 200]) {
        const response = await worker.fetch(request(JSON.stringify(reportV2)), env);
        assert.equal(response.status, expected);
        assert.deepEqual(await response.json(), { feedbackId });
    }
    assert.deepEqual(JSON.parse(env.objects.get(feedbackId + ".json")), reportV2);
});

test("rejects free text, unrecognized sources and malformed or oversized diagnostics", async () => {
    const env = storage();
    const withEvent = changed => [{ ...diagnostic, event: { ...diagnostic.event, ...changed } }];
    for (const diagnostics of [
        withEvent({ message: "synthetic private text" }),
        withEvent({ kind: ["app_crash"] }),
        withEvent({ exception: "java.lang.Error\n" }),
        withEvent({ operation: "arbitrary_operation" }),
        withEvent({ frames: [{ owner: "a.AABBCCDDEEFF", method: "send", line: 42 }] }),
        withEvent({ frames: [{ owner: "192.0.2.42", method: "send", line: 42 }] }),
        withEvent({ frames: [{ owner: "a.b", method: "send", line: 42, file: "secret.kt" }] }),
        withEvent({ frames: Array(9).fill(diagnostic.event.frames[0]) }),
        [{ ...diagnostic, source: "com.android.bluetooth" }], Array(9).fill(diagnostic),
    ]) {
        assert.equal((await worker.fetch(request(JSON.stringify({ ...reportV2, diagnostics })), env)).status, 422);
    }
    assert.equal(env.objects.size, 0);
});

test("stores the validated JSON tree without discarded duplicate values or transport headers", async () => {
    const env = storage();
    const raw = '{"model":"AA:BB:CC:DD:EE:FF",' + JSON.stringify(report).slice(1);
    const response = await worker.fetch(request(raw, { "CF-Connecting-IP": "192.0.2.123" }), env);
    assert.equal(response.status, 201);
    const saved = env.objects.get(feedbackId + ".json");
    assert.deepEqual(JSON.parse(saved), report);
    assert.ok(!saved.includes("AA:BB:CC:DD:EE:FF"));
    assert.ok(!saved.includes("192.0.2.123"));
});

test("rejects huge bodies even without Content-Length, bad JSON, and invalid request metadata", async () => {
    const env = storage();
    const body = new ReadableStream({
        start(controller) {
            controller.enqueue(new Uint8Array(8_192));
            controller.enqueue(new Uint8Array(8_193));
            controller.close();
        },
    });
    assert.equal((await worker.fetch(request(body), env)).status, 413);
    assert.equal((await worker.fetch(request("{"), env)).status, 400);
    assert.equal((await worker.fetch(request("{}", { "X-Report-Id": "invalid" }), env)).status, 400);
    assert.equal((await worker.fetch(request("{}", { "Content-Type": "text/plain" }), env)).status, 415);
    assert.equal(env.objects.size, 0);
});

test("does not acknowledge a throttled or failed write", async () => {
    const env = storage();
    env.UPLOAD_LIMIT.limit = async () => ({ success: false });
    const limited = await worker.fetch(request(), env);
    assert.equal(limited.status, 429);
    assert.ok(limited.headers.get("Retry-After"));
    env.UPLOAD_LIMIT.limit = async () => ({ success: true });
    env.REPORTS.put = async () => { throw new Error("Test storage failure"); };
    const failed = await worker.fetch(request(), env);
    assert.equal(failed.status, 503);
    assert.deepEqual(await failed.json(), { error: "storage_unavailable" });
    assert.equal(env.objects.size, 0);
});
