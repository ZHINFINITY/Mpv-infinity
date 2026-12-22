#!/usr/bin/env python3
"""Watch PR #231: CI runs + CodeRabbit review threads, every 5 minutes."""
import json, os, time, urllib.request

TOK = os.environ.get("GITHUB_TOKEN", "")
H = {"Authorization": "Bearer " + TOK, "Accept": "application/vnd.github+json", "User-Agent": "mpv-infinity-ci"}
REPO = "ZHINFINITY/Mpv-infinity"
PR = 231
HEAD = "3e8f674e"


def api(path):
    req = urllib.request.Request(f"https://api.github.com{path}", headers=H)
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)


def snapshot():
    out = {"runs": {}, "threads": []}
    try:
        data = api(f"/repos/{REPO}/actions/runs?head_sha={HEAD}&per_page=10")
        for run in data.get("workflow_runs", []):
            out["runs"][run["id"]] = (run["status"], run["conclusion"], run["name"])
    except Exception as e:
        out["runs_error"] = str(e)[:120]
    try:
        review_threads = api(f"/graphql", None)  # placeholder, replaced below
    except Exception:
        pass
    # CodeRabbit comments via REST: issue comments + review comments
    out["coderabbit"] = []
    try:
        comments = api(f"/repos/{REPO}/issues/{PR}/comments?per_page=50")
        for c in comments:
            if "coderabbitai" in (c.get("user", {}).get("login") or "").lower():
                body = c.get("body") or ""
                actionable = [ln for ln in body.splitlines() if ln.strip().startswith(("- [ ]", "- [x]"))]
                out["coderabbit"].append({"id": c["id"], "checklist": actionable[:40]})
    except Exception as e:
        out["comments_error"] = str(e)[:120]
    return out


def main():
    prev = None
    for i in range(288):  # up to 24h
        try:
            s = snapshot()
        except Exception as e:
            print(f"{time.strftime('%H:%M:%S')} snap_error {e}", flush=True)
            time.sleep(300)
            continue
        key = json.dumps(s, sort_keys=True)
        if key != prev:
            runs = {rid: f"{st}/{cc}" for rid, (st, cc, nm) in s["runs"].items()}
            print(f"{time.strftime('%H:%M:%S')} runs={runs}", flush=True)
            for c in s["coderabbit"]:
                print(f"CODERABBIT comment {c['id']} items={len(c['checklist'])}", flush=True)
                for item in c["checklist"]:
                    print(f"  {item[:180]}", flush=True)
            prev = key
            runs_state = [(st, cc) for st, cc, _ in s["runs"].values()]
            if runs_state and all(cc in ("success", "failure", "cancelled") for _, cc in runs_state):
                print(f"FINAL all-runs-concluded {[ (st, cc) for st, cc in runs_state ]}", flush=True)
        time.sleep(300)
    print("WATCH_END", flush=True)


if __name__ == "__main__":
    main()
