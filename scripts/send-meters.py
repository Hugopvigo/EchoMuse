#!/usr/bin/env python3
"""Push usage meters (e.g. Claude Code statusLine or server metrics) to EchoMuse :8181/meters."""
import json
import os
import sys
import urllib.request

CONFIG_PATH = os.path.expanduser("~/.config/echomuse/meters.json")


def main() -> None:
    if not os.path.exists(CONFIG_PATH):
        return
    with open(CONFIG_PATH, "r", encoding="utf-8") as fh:
        cfg = json.load(fh)
    url = cfg.get("url", "").strip()
    key = cfg.get("key", "").strip()
    if not url or not key or not url.startswith(("http://", "https://")):
        return

    raw = sys.stdin.read().strip()
    if not raw:
        return
    try:
        payload = json.loads(raw)
    except json.JSONDecodeError:
        return

    # Accept either native EchoMuse meters JSON or Claude Code statusLine JSON
    if "rows" not in payload:
        rows = []
        rl = payload.get("rate_limits") or {}
        if "five_hour" in rl and isinstance(rl["five_hour"], dict):
            rows.append({
                "label": "5-Hour",
                "percent": int(round(rl["five_hour"].get("used_percentage") or 0)),
                "resets_at": rl["five_hour"].get("resets_at"),
            })
        if "seven_day" in rl and isinstance(rl["seven_day"], dict):
            rows.append({
                "label": "Weekly",
                "percent": int(round(rl["seven_day"].get("used_percentage") or 0)),
                "resets_at": rl["seven_day"].get("resets_at"),
            })
        payload = {"title": cfg.get("title", "Usage"), "note": cfg.get("note", ""), "rows": rows}

    body = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        method="POST",
        headers={
            "Authorization": f"Bearer {key}",
            "Content-Type": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=3):
            pass
    except Exception:
        pass


if __name__ == "__main__":
    main()
