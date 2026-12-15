#!/usr/bin/env python3
"""Push cloudflare-worker/rules/{hotfix.txt,sniff-rules.json} to the live Yue Hub worker.

The worker keeps them in KV, so rule changes go live without a redeploy. The admin key is
read from ~/.config/yue/worker-admin-key and is never printed.

  python3 scripts/push_worker_rules.py            # push both
  python3 scripts/push_worker_rules.py hotfix     # push one
  python3 scripts/push_worker_rules.py --reset sniff   # go back to the copy bundled at deploy
"""
import json
import os
import sys
import urllib.parse
import urllib.request

BASE = os.environ.get("YUE_HUB_URL", "https://yue-hub-worker.tichphong.workers.dev")
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "cloudflare-worker", "rules")
FILES = {"hotfix": "hotfix.txt", "sniff": "sniff-rules.json"}


def main() -> int:
    args = sys.argv[1:]
    reset = "--reset" in args
    kinds = [a for a in args if a != "--reset"] or list(FILES)
    with open(os.path.expanduser("~/.config/yue/worker-admin-key"), encoding="utf-8") as f:
        key = f.read().strip()
    for kind in kinds:
        if kind not in FILES:
            print(f"unknown kind {kind}")
            return 2
        url = f"{BASE}/admin/rules/{kind}?key={urllib.parse.quote(key)}"
        if reset:
            req = urllib.request.Request(url, method="DELETE")
        else:
            with open(os.path.join(ROOT, FILES[kind]), "rb") as f:
                body = f.read()
            if kind == "sniff":
                json.loads(body)
            req = urllib.request.Request(url, data=body, method="PUT",
                                         headers={"Content-Type": "text/plain; charset=utf-8", "User-Agent": "YueHubAdmin/1.0"})
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                print(kind, r.status, r.read().decode())
        except urllib.error.HTTPError as e:
            print(kind, e.code, e.read().decode())
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
