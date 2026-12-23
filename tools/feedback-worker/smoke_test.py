"""Submit one synthetic report and verify the public API contract."""

import argparse
import json
import time
from urllib.error import HTTPError
from urllib.request import HTTPRedirectHandler, Request, build_opener
from uuid import uuid4


COMPONENTS = ("com.android.bluetooth", "com.xiaomi.bluetooth", "com.milink.service", "com.android.settings")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def verify(origin, diagnostics=False, fixture=None):
    request_id = uuid4().hex
    feedback_id = "OP-" + request_id.upper()
    payload = {
        "schemaVersion": 1, "appVersion": "service-smoke", "appVersionCode": 0,
        "manufacturer": "Synthetic", "model": "Deployment verification", "rom": None,
        "androidSdk": 35, "hyperOsMajor": 3, "frameworkVersion": None, "frameworkApi": None,
        "bluetoothResponsive": False,
        "components": [
            {"packageName": name, "version": None, "versionCode": None, "inScope": None,
             "queryState": "no_reply", "receipts": []}
            for name in COMPONENTS
        ],
    }
    if diagnostics:
        now = time.time_ns() // 1_000_000
        payload.update(schemaVersion=2, appVersionCode=30, diagnostics=[
            {"source": "moe.chenxy.oppopods", "process": "main", "event": {
                "kind": "app_crash", "operation": "process", "at": now, "versionCode": 30,
                "exception": "java.lang.IllegalStateException", "cause": "java.io.IOException",
                "frames": [{"owner": "synthetic.FeedbackProbe", "method": "run", "line": 42}],
                "command": None, "status": None,
            }},
            {"source": "com.android.bluetooth", "process": "main", "event": {
                "kind": "control_error", "operation": "control_rejected", "at": now, "versionCode": 30,
                "exception": None, "cause": None, "frames": [], "command": 0x0403, "status": 0x0E,
            }},
        ])
    submitted = payload
    if fixture is not None:
        submitted = fixture.read().encode()
        payload = json.loads(submitted)
        if payload.get("manufacturer") != "Synthetic" or payload.get("schemaVersion") != 2:
            raise ValueError("Expected synthetic diagnostics fixture")
    headers = {
        "User-Agent": "OppoPods-Feedback/1.0", "Content-Type": "application/json",
        "X-Report-Id": request_id,
    }
    print(f"Synthetic report {feedback_id}", flush=True)
    opener = build_opener(NoRedirect)

    def request(path, expected, body=None):
        data = body if body is None or isinstance(body, bytes) else json.dumps(body).encode()
        query = Request(origin + path, data=data, headers=headers)
        try:
            with opener.open(query, timeout=15) as response:
                status, result = response.status, response.read(1024)
        except HTTPError as response:
            with response:
                status, result = response.code, response.read(1024)
        if status != expected:
            raise RuntimeError(f"{query.get_method()} {path} returned {status}, expected {expected}")
        print(f"{query.get_method()} {path} {status}", flush=True)
        return result

    for expected in (201, 200):
        response = json.loads(request("/v1/reports", expected, submitted))
        if response != {"feedbackId": feedback_id}:
            raise RuntimeError("Unexpected feedback receipt")
    different_sdk = 36 if payload["androidSdk"] == 35 else 35
    request("/v1/reports", 409, {**payload, "androidSdk": different_sdk})
    request("/v1/reports", 422, {**payload, "unexpected": True})
    request("/v1/reports", 413, {"large": "x" * (16 * 1024)})
    request("/v1/reports", 405)
    request("/v1/reports/" + feedback_id, 404)
    print(feedback_id)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local", action="store_true", help="target Wrangler on 127.0.0.1:8787")
    parser.add_argument("--diagnostics", action="store_true", help="submit a synthetic v2 diagnostic report")
    parser.add_argument("--fixture", type=argparse.FileType(encoding="utf-8"), help="use a synthetic v2 JVM fixture")
    args = parser.parse_args()
    verify("http://127.0.0.1:8787" if args.local else "https://feedback.rivet.xin", args.diagnostics, args.fixture)
