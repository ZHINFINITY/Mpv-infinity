#!/usr/bin/env python3
"""Watch PR #231: CI runs + CodeRabbit review threads, every 5 minutes.

Polls the PR's current head SHA (refreshed every poll so pushes are tracked),
follows run-list pagination, prints snapshot errors, and reports completion
when every matching run has status "completed".
"""
import json, os, time, urllib.request

TOK = os.environ.get("GITHUB_TOKEN", "")
H = {"Authorization": "Bearer " + TOK, "Accept": "application/vnd.github+json", "User-Agent": "mpv-infinity-ci"}
REPO = "ZHINFINITY/Mpv-infinity"
PR = 231


def api(path):
    req = urllib.request.Request(f"https://api.github.com{path}", headers=H)
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)


def pr_head_sha():
    data = api(f"/repos/{REPO}/pulls/{PR}")
    return data["head"]["sha"]


def all_runs_for(head_sha):
    """Fetch every page of runs for this head SHA."""
    runs = []
    page = 1
    while True:
        data = api(f"/repos/{REPO}/actions/runs?head_sha={head_sha}&per_page=100&page={page}")
        batch = data.get("workflow_runs", [])
        runs.extend(batch)
        if len(batch) < 100 or page >= 10:
            break
        page += 1
    return runs


def open_review_threads():
    out = []
    cursor = None
    while True:
        q = {
            "query": (
                'query($cursor: String) { repository(owner: "ZHINFINITY", name: "Mpv-infinity") { '
                "pullRequest(number: %d) { reviewThreads(first: 60, after: $cursor) { "
                "pageInfo { hasNextPage endCursor } nodes { id isResolved path line "
                "comments(first: 2) { nodes { body } } } } } } }"
            )
            % PR,
            "variables": {"cursor": cursor},
        }
        req = urllib.request.Request(
            "https://api.github.com/graphql",
            data=json.dumps(q).encode(),
            headers={**H, "Content-Type": "application/json"},
        )
        with urllib.request.urlopen(req, timeout=30) as r:
            data = json.load(r)
        conn = data["data"]["repository"]["pullRequest"]["reviewThreads"]
        out.extend(n for n in conn["nodes"] if not n["isResolved"])
        if not conn["pageInfo"]["hasNextPage"]:
            return out
        cursor = conn["pageInfo"]["endCursor"]


def snapshot():
    out = {"runs": {}, "coderabbit": [], "open_threads": []}
    try:
        head = pr_head_sha()
        out["head"] = head
        for run in all_runs_for(head):
            out["runs"][run["id"]] = (run["status"], run["conclusion"], run["name"])
    except Exception as e:
        out["runs_error"] = str(e)[:160]
    try:
        comments = api(f"/repos/{REPO}/issues/{PR}/comments?per_page=50")
        for c in comments:
            if "coderabbitai" in (c.get("user", {}).get("login") or "").lower():
                body = c.get("body") or ""
                actionable = [ln for ln in body.splitlines() if ln.strip().startswith(("- [ ]", "- [x]"))]
                out["coderabbit"].append({"id": c["id"], "checklist": actionable[:40]})
    except Exception as e:
        out["comments_error"] = str(e)[:160]
    try:
        for n in open_review_threads():
            body = n["comments"]["nodes"][0]["body"] if n["comments"]["nodes"] else ""
            out["open_threads"].append({"id": n["id"], "path": n.get("path"), "line": n.get("line"), "body": body[:400]})
    except Exception as e:
        out["threads_error"] = str(e)[:160]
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
        for field in ("runs_error", "comments_error", "threads_error"):
            if field in s:
                print(f"{time.strftime('%H:%M:%S')} {field}: {s[field]}", flush=True)
        key = json.dumps(s, sort_keys=True)
        if key != prev:
            runs = {rid: f"{st}/{cc}" for rid, (st, cc, nm) in s["runs"].items()}
            print(f"{time.strftime('%H:%M:%S')} head={s.get('head', '?')[:8]} runs={runs}", flush=True)
            for c in s["coderabbit"]:
                print(f"CODERABBIT comment {c['id']} items={len(c['checklist'])}", flush=True)
                for item in c["checklist"]:
                    print(f"  {item[:180]}", flush=True)
            for t in s["open_threads"]:
                first = (t["body"] or "").strip().splitlines()
                title = next((ln for ln in first if ln.strip() and not ln.strip().startswith("<")), "")[:150]
                print(f"OPEN_THREAD {t['id']} {t['path']}:{t['line']} {title}", flush=True)
            prev = key
            runs_state = [(st, cc) for st, cc, _ in s["runs"].values()]
            if runs_state and all(st == "completed" for st, _ in runs_state):
                print(f"FINAL all-runs-concluded {runs_state}", flush=True)
        time.sleep(300)
    print("WATCH_END", flush=True)


if __name__ == "__main__":
    main()
