"""Exercise worker crash recovery against an isolated Compose project."""

import json
import os
from pathlib import Path
import struct
import subprocess
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4
import zlib


ROOT = Path(__file__).resolve().parents[1]
PROJECT = f"visitlog-recovery-{uuid4().hex[:8]}"
ENVIRONMENT = {
    **os.environ,
    "MYSQL_PORT": "0",
    "BACKEND_PORT": "0",
    "FRONTEND_PORT": "0",
    "VISITLOG_ANALYSIS_LEASE": "PT20S",
    "VISITLOG_ANALYSIS_CLAIM_DELAY": "PT8S",
}


def compose(*args, capture=False, check=True):
    result = subprocess.run(
        ["docker", "compose", "--env-file", ".env.example", "-p", PROJECT, *args],
        cwd=ROOT, env=ENVIRONMENT, check=check, text=True, capture_output=capture,
    )
    return result.stdout.strip() if capture else None


def png(red):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(bytes([0, red, 0, 0])))
        + chunk(b"IEND", b"")
    )


def request(base, path, *, method="GET", data=None, headers=None, owner=1, expected=200):
    all_headers = {"X-User-Id": str(owner), **(headers or {})}
    if isinstance(data, dict):
        data = json.dumps(data).encode()
        all_headers["Content-Type"] = "application/json"
    req = Request(f"{base}{path}", method=method, data=data, headers=all_headers)
    try:
        response = urlopen(req, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        body = response.read()
        assert response.status == expected, (method, path, expected, response.status, body)
        return json.loads(body) if body else None


def wait_for_status(base, path, expected, *, timeout=65):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        batch = request(base, path)
        if batch["status"] == expected:
            return batch
        if batch["status"] == "FAILED":
            break
        time.sleep(0.25)
    raise AssertionError(f"Expected {expected}, last batch status: {batch}")


def verify():
    compose("up", "--build", "--wait", "--wait-timeout", "180")
    base = f"http://{compose('port', 'frontend', '5173', capture=True)}"
    assert request(base, "/actuator/health")["status"] == "UP"
    base += "/api/v1"
    boundary = uuid4().hex
    payload = b""
    for index, red in enumerate((32, 192)):
        payload += (
            f'--{boundary}\r\nContent-Disposition: form-data; name="photos"; '
            f'filename="synthetic-{index}.png"\r\nContent-Type: image/png\r\n\r\n'
        ).encode() + png(red) + b"\r\n"
    payload += f"--{boundary}--\r\n".encode()

    def upload(expected):
        return request(base, "/uploads", method="POST", data=payload, expected=expected, headers={
            "Content-Type": f"multipart/form-data; boundary={boundary}",
            "Idempotency-Key": boundary,
        })

    receipt = upload(202)
    path = f"/uploads/{receipt['batchId']}"
    assert len(receipt["accepted"]) == 2 and receipt["draftIds"] == []
    first = wait_for_status(base, path, "RUNNING")
    assert first["revision"] == 1 and first["attempts"] == 1 and not first["editable"]

    worker_id = compose("ps", "-q", "worker", capture=True)
    compose("kill", "-s", "SIGKILL", "worker")
    exit_code = subprocess.check_output(
        ["docker", "inspect", "--format", "{{.State.ExitCode}}", worker_id], text=True,
    ).strip()
    assert exit_code == "137", exit_code
    replay = upload(200)
    assert replay["batchId"] == receipt["batchId"] and replay["draftIds"] == []
    request(base, f"{path}/analysis", method="POST", owner=2, expected=404)
    request(base, f"{path}/analysis", method="POST", expected=409)
    request(base, f"{path}/drafts", method="POST", data={}, expected=409)
    assert request(base, path)["status"] == "RUNNING"
    print("SIGKILL exit 137; API served replay and enforced ownership and edit gating.", flush=True)

    compose("start", "worker")
    ready = wait_for_status(base, path, "READY")
    assert ready["attempts"] == 2 and ready["revision"] == 1
    assert ready["editable"] and ready["processedPhotoCount"] == 2 and ready["draftCount"] == 1
    print("Expired lease recovered in attempt 2; both photos appeared in one draft.", flush=True)

    first_draft, = request(base, f"{path}/drafts")
    second_draft = request(base, f"{path}/drafts", method="POST", data={}, expected=201)
    moved, = first_draft["photos"][:1]
    request(base, f"{path}/drafts/move", method="POST", data={
        "photoIds": [moved["id"]],
        "targetDraftId": second_draft["id"],
        "targetVersion": second_draft["version"],
    })
    first_draft, second_draft = request(base, f"{path}/drafts")
    first_path = f"/drafts/{first_draft['id']}"
    second_path = f"/drafts/{second_draft['id']}"
    place = request(base, "/places", method="POST", expected=201, data={
        "name": "Synthetic recovery location",
        "latitude": 37.5,
        "longitude": 127,
    })
    edited = {
        "localDate": "2026-01-04", "localTime": "11:45",
        "note": "Confirmed synthetic note", "companion": "Demo", "placeId": place["id"],
    }
    first_draft = request(base, first_path, method="PATCH", data={**edited, "version": first_draft["version"]})
    visit = request(base, f"{first_path}/confirm", method="POST", expected=201, data={
        "version": first_draft["version"],
    })
    visit_path = f"/visits/{visit['id']}"

    submitted = request(base, f"{path}/analysis", method="POST", expected=202)
    assert submitted["revision"] == 2 and submitted["editable"]
    running = wait_for_status(base, path, "RUNNING")
    assert running["editable"] and running["revision"] == 2
    compose("pause", "worker")
    request(base, second_path, method="PATCH", data={
        **edited, "localDate": "2026-02-07", "note": "Updated open synthetic draft",
        "version": second_draft["version"],
    })
    updated_visit = request(base, visit_path, method="PATCH", data={
        **edited, "note": "Updated confirmed synthetic visit", "version": visit["version"],
    })
    before = request(base, f"{path}/drafts")
    compose("run", "--detach", "--no-deps", "--name", f"{PROJECT}-takeover", "worker")
    analyzed = wait_for_status(base, path, "READY")
    assert analyzed["revision"] == 2 and analyzed["attempts"] == 2 and analyzed["proposedDraftCount"] == 1
    compose("unpause", "worker")
    deadline = time.monotonic() + 12
    while "attempt 1 lost its lease." not in compose("logs", "--no-color", "worker", capture=True):
        assert time.monotonic() < deadline, "Resumed worker did not report its stale lease"
        time.sleep(0.5)
    assert request(base, path) == analyzed
    assert request(base, f"{path}/drafts") == before
    assert request(base, visit_path) == updated_visit
    assert request(base, "/visits?from=2026-01-04&to=2026-01-04") == [updated_visit]
    pins = request(base, "/visits/map?from=2026-01-04&to=2026-01-04")
    assert [pin["visits"][0]["id"] for pin in pins] == [updated_visit["id"]]
    print("A second worker completed reanalysis; the resumed worker left edits and photo links intact.", flush=True)
    print("The confirmed visit remained visible in both date-filtered views.", flush=True)


if __name__ == "__main__":
    try:
        verify()
    except Exception:
        compose("logs", "--tail", "40", "backend", "worker", check=False)
        raise
    finally:
        compose("unpause", "worker", capture=True, check=False)
        compose("down", "--remove-orphans", "--volumes", check=False)
