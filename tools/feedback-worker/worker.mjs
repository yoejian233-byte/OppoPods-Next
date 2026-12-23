import { validReport } from "./schema.mjs";

const maxBytes = 16 * 1024;

function reply(status, value, headers = {}) {
    return Response.json(value, { status, headers: { "Cache-Control": "no-store", ...headers } });
}

// Bound the stream itself because Content-Length can be missing.
async function readPayload(request) {
    const reader = request.body.getReader();
    const bytes = new Uint8Array(maxBytes);
    let size = 0;
    try {
        for (;;) {
            const { value, done } = await reader.read();
            if (done) break;
            if (size + value.length > maxBytes) {
                await reader.cancel();
                return null;
            }
            bytes.set(value, size);
            size += value.length;
        }
    } finally {
        reader.releaseLock();
    }
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes.subarray(0, size));
}

export default {
    async fetch(request, env) {
        if (new URL(request.url).pathname !== "/v1/reports") {
            return reply(404, { error: "not_found" });
        }
        if (request.method !== "POST") {
            return reply(405, { error: "method_not_allowed" }, { Allow: "POST" });
        }
        const requestId = request.headers.get("X-Report-Id") ?? "";
        if (requestId.length !== 32 || !/^[0-9a-f]{12}4[0-9a-f]{3}[89ab][0-9a-f]{15}$/.test(requestId)) {
            return reply(400, { error: "invalid_report_id" });
        }
        const contentType = request.headers.get("Content-Type")?.split(";")[0].trim().toLowerCase();
        if (contentType !== "application/json" || !request.body) {
            return reply(415, { error: "expected_json" });
        }
        if (Number(request.headers.get("Content-Length")) > maxBytes) {
            return reply(413, { error: "report_too_large" });
        }
        try {
            // The CDN provides this header. It is used for throttling and omitted from the stored report.
            const key = request.headers.get("CF-Connecting-IP") ?? "unknown";
            if (!(await env.UPLOAD_LIMIT.limit({ key })).success) {
                return reply(429, { error: "rate_limited" }, { "Retry-After": "60" });
            }
        } catch {
            return reply(503, { error: "service_unavailable" });
        }
        let payload;
        try {
            const body = await readPayload(request);
            if (body === null) return reply(413, { error: "report_too_large" });
            const report = JSON.parse(body);
            if (!validReport(report)) return reply(422, { error: "invalid_report" });
            // Persist the validated tree, including only the final value of any repeated JSON key.
            payload = JSON.stringify(report, null, 2);
        } catch {
            return reply(400, { error: "invalid_json" });
        }

        const feedbackId = "OP-" + requestId.toUpperCase();
        const objectKey = feedbackId + ".json";
        try {
            const stored = await env.REPORTS.put(objectKey, payload, {
                onlyIf: new Headers({ "If-None-Match": "*" }),
                httpMetadata: { contentType: "application/json; charset=utf-8" },
            });
            if (stored) return reply(201, { feedbackId });

            // A retry after a lost response may confirm the same object, but cannot overwrite it.
            const existing = await env.REPORTS.get(objectKey);
            if (!existing) return reply(503, { error: "storage_unavailable" });
            if (await existing.text() === payload) return reply(200, { feedbackId });
            return reply(409, { error: "report_id_conflict" });
        } catch {
            return reply(503, { error: "storage_unavailable" });
        }
    },
};
