"""Pull immutable OppoPods reports from a private R2 bucket into a local archive."""

import json
import os
import re
import sys
import tempfile
import time
from contextlib import closing
from pathlib import Path


REPORT_KEY = re.compile(r"OP-[A-F0-9]{12}4[A-F0-9]{3}[89AB][A-F0-9]{15}\.json")
R2_ENDPOINT = re.compile(r"https://[0-9a-f]{32}\.r2\.cloudflarestorage\.com")
BUCKET = "oppopods-feedback"
MAX_ARCHIVE_BYTES = 64 * 1024
RETENTION_SECONDS = 90 * 86400


def archive_report(client, key, modified, destination):
    result = client.get_object(Bucket=BUCKET, Key=key)
    with closing(result["Body"]) as body:
        data = body.read(MAX_ARCHIVE_BYTES + 1)
    if len(data) > MAX_ARCHIVE_BYTES:
        raise ValueError("Report exceeded archive size limit")

    report = json.loads(data)
    if not isinstance(report, dict) or type(report.get("schemaVersion")) is not int or report["schemaVersion"] not in (1, 2):
        raise ValueError("Unsupported report schema")

    fd, temporary = tempfile.mkstemp(prefix=".report-", dir=destination.parent)
    try:
        with os.fdopen(fd, "wb") as output:
            output.write(data)
            output.flush()
            os.fsync(output.fileno())
        os.utime(temporary, (modified, modified))
        try:
            os.link(temporary, destination)
        except FileExistsError:
            return False
    finally:
        Path(temporary).unlink()
    return True


def pull_reports(client, archive, now):
    archive.mkdir(mode=0o700, parents=True, exist_ok=True)
    cutoff = now - RETENTION_SECONDS
    fetched = 0
    errors = 0
    oldest_missing = 0
    pages = client.get_paginator("list_objects_v2")
    for page in pages.paginate(Bucket=BUCKET, Prefix="OP-"):
        for item in page.get("Contents", []):
            key = item["Key"]
            if not REPORT_KEY.fullmatch(key):
                continue
            modified = item["LastModified"].timestamp()
            destination = archive / key
            if modified <= cutoff or destination.exists():
                continue
            try:
                if item["Size"] > MAX_ARCHIVE_BYTES:
                    raise ValueError("Report exceeded archive size limit")
                if archive_report(client, key, modified, destination):
                    fetched += 1
            except Exception as error:
                errors += 1
                oldest_missing = max(oldest_missing, int(now - modified))
                print(f"Archive failed for {key}: {type(error).__name__}", file=sys.stderr)

    expired = 0
    for path in archive.iterdir():
        if REPORT_KEY.fullmatch(path.name) and not path.is_symlink() and path.is_file():
            if path.stat().st_mtime <= cutoff:
                path.unlink()
                expired += 1
    print(f"Archived {fetched}, expired {expired}, errors {errors}, oldest unsynced seconds {oldest_missing}")
    return int(errors != 0)


def main():
    from boto3 import client
    from botocore.config import Config

    os.umask(0o077)
    try:
        endpoint = os.environ["OPPOPODS_R2_ENDPOINT"]
        if not R2_ENDPOINT.fullmatch(endpoint):
            raise ValueError("Invalid R2 endpoint")
        storage = client(
            "s3", endpoint_url=endpoint, region_name="auto",
            aws_access_key_id=os.environ["AWS_ACCESS_KEY_ID"],
            aws_secret_access_key=os.environ["AWS_SECRET_ACCESS_KEY"],
            config=Config(connect_timeout=10, read_timeout=15, retries={"max_attempts": 3}),
        )
        return pull_reports(storage, Path(os.environ["OPPOPODS_ARCHIVE"]), time.time())
    except Exception as error:
        print(f"Feedback sync failed: {type(error).__name__}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
