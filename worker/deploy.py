#!/usr/bin/env python3
"""Deploy the E-Train Tracking Worker via the Cloudflare REST API.

Uses the registered custom.cloudflare credential (never in this file).
Reads the 3 secrets from .dev.vars at runtime and sends them in request
bodies only. Prints statuses, never secret values.

Usage: python3 deploy.py
"""
import json
import os
import sys

sys.path.insert(0, "/home/hatch/workspace/custom-connectors/custom.cloudflare/bin")
import cf_api

ACCOUNT_ID = "7287563c8756440e7fe8d911049e6bd7"
SCRIPT_NAME = "etrain-tracking"
HERE = os.path.dirname(os.path.abspath(__file__))


def read_dev_vars(path):
    values = {}
    with open(path) as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def main():
    script_file = os.path.join(HERE, "dist", "index.js")
    meta = json.dumps({
        "main_module": "index.js",
        "compatibility_date": "2026-11-30",
        "triggers": {"crons": ["*/2 * * * *"]},
    })
    data, content_type = cf_api.build_multipart(script_file, meta)
    result = cf_api.call(
        "PUT",
        "/client/v4/accounts/%s/workers/scripts/%s" % (ACCOUNT_ID, SCRIPT_NAME),
        data=data, content_type=content_type,
    )
    assert result.get("success"), result
    script = result["result"]
    print("uploaded script id=%s modified_on=%s" % (script.get("id"), script.get("modified_on")))

    # Cron triggers are NOT picked up from the upload metadata; set them
    # with the schedules endpoint (bare JSON array, not {"schedules": ...}).
    result = cf_api.call(
        "PUT",
        "/client/v4/accounts/%s/workers/scripts/%s/schedules" % (ACCOUNT_ID, SCRIPT_NAME),
        data=json.dumps([{"cron": "*/2 * * * *"}]).encode(),
        content_type="application/json",
    )
    assert result.get("success"), result
    print("cron set: %s" % json.dumps(result["result"]["schedules"]))

    # workers.dev is DISABLED by default for API-uploaded scripts; enable it
    # (POST, not PATCH — PATCH returns 405 for this endpoint).
    result = cf_api.call(
        "POST",
        "/client/v4/accounts/%s/workers/scripts/%s/subdomain" % (ACCOUNT_ID, SCRIPT_NAME),
        data=json.dumps({"enabled": True}).encode(),
        content_type="application/json",
    )
    assert result.get("success"), result
    print("workers.dev enabled: %s" % json.dumps(result["result"]))

    secrets = read_dev_vars(os.path.join(HERE, ".dev.vars"))
    for name in ("WEB_API_KEY", "SERVICE_EMAIL", "SERVICE_PASSWORD"):
        if name not in secrets or not secrets[name]:
            raise SystemExit("missing secret in .dev.vars: %s" % name)
        body = json.dumps({"name": name, "text": secrets[name], "type": "secret_text"})
        result = cf_api.call(
            "PUT",
            "/client/v4/accounts/%s/workers/scripts/%s/secrets" % (ACCOUNT_ID, SCRIPT_NAME),
            data=body.encode(), content_type="application/json",
        )
        assert result.get("success"), result
        print("secret set: %s" % name)

    schedules = cf_api.call(
        "GET",
        "/client/v4/accounts/%s/workers/scripts/%s/schedules" % (ACCOUNT_ID, SCRIPT_NAME),
    )
    print("schedules: %s" % json.dumps(schedules.get("result")))


if __name__ == "__main__":
    main()
