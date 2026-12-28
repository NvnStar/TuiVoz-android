"""GitHub identity, Actions artifact and build provenance checks."""

import io
import json
import os
import re
import shutil
import subprocess
import time
import zipfile
from pathlib import Path

from release_apk import PACKAGE, UNSIGNED, ReleaseError, require, sha


REPOSITORY_ID = 1511474322
BUILD = ".github/workflows/release-build.yml"
PUBLISH = ".github/workflows/release-publish.yml"
GH_SHA256 = "2b97bfda7384af0f6015b4dbe90e5179e85d875e0f074d83b29a38c62ac11bba"
MAX_ARCHIVE = 128 * 1024 * 1024


def encode(value):
    return (json.dumps(value, indent=2, sort_keys=True) + "\n").encode()


def gh(*args, body=None):
    executable = shutil.which("gh")
    require(executable, "Install a trusted GitHub CLI (gh) and put it on PATH")
    if os.environ.get("GITHUB_ACTIONS") == "true":
        require(sha(Path(executable).read_bytes()) == GH_SHA256,
                "Use the pinned GitHub CLI from scripts/install-release-gh.sh in GitHub Actions")
    env = dict(os.environ, GH_HOST="github.com", GH_PROMPT_DISABLED="1", GH_NO_UPDATE_NOTIFIER="1")
    env.pop("GH_DEBUG", None)
    env.pop("GH_REPO", None)
    result = subprocess.run([executable, *args], input=body, capture_output=True, env=env, timeout=120)
    if result.returncode:
        status = re.search(rb"HTTP [0-9]{3}", result.stderr)
        detail = status[0].decode() if status else "check authentication, network and verification policy"
        raise ReleaseError(f"GitHub {args[0]} failed: {detail}")
    return result.stdout


def api(path, *, method="GET", data=None):
    body = encode(data) if data is not None else None
    flags = ["--input", "-", "-H", "Content-Type: application/json"] if body else []
    return json.loads(gh("api", path, "--method", method, *flags, body=body))


def repository():
    repo = api(f"repositories/{REPOSITORY_ID}")
    name = repo["full_name"]
    require(repo["id"] == REPOSITORY_ID and repo["visibility"] == "public" and not repo["fork"]
            and repo["default_branch"] == "main" and re.fullmatch(r"[\w-]+/TuiVoz-android", name, re.I | re.ASCII),
            "Wrong repository or default branch")
    return name


def check_refs(repo, tag, commit):
    require(re.fullmatch("[a-f0-9]{40}", commit), "Invalid commit")
    branch = api(f"repos/{repo}/branches/main")
    require(branch["protected"] is True and branch["commit"]["sha"] == commit,
            "Release must be at the current protected main tip")
    ref = api(f"repos/{repo}/git/ref/tags/{tag}")["object"]
    if ref["type"] == "tag":
        annotated = api(f"repos/{repo}/git/tags/{ref['sha']}")
        require(annotated["tag"] == tag, "Annotated tag mismatch")
        ref = annotated["object"]
    require(ref["type"] == "commit" and ref["sha"] == commit, "Tag does not point to the approved commit")


def successful_run(repo, workflow, branch, commit, *, wait=False):
    path = f"repos/{repo}/actions/workflows/{workflow}/runs?event=push&head_sha={commit}&per_page=100"
    start = time.monotonic()
    announced = False
    while True:
        result = api(path)
        runs = [r for r in result["workflow_runs"] if r["head_branch"] == branch]
        require(result["total_count"] <= 100 and len(runs) <= 1, f"Ambiguous {workflow} push run")
        if not wait or (runs and runs[0]["status"] == "completed"):
            break
        # Only the interactive client waits: allow two minutes for GitHub to
        # register a just-pushed tag and up to an hour for the build to finish.
        require(time.monotonic() - start < (3600 if runs else 120), "Timed out; check the release build in Actions")
        if not announced:
            print(f"Waiting for {workflow} on {branch}…")
            announced = True
        time.sleep(15)
    require(runs, f"Missing {workflow} push run; check Actions")
    run = runs[0]
    require(run["path"] == f".github/workflows/{workflow}" and run["event"] == "push"
            and run["head_sha"] == commit and run["repository"]["id"] == REPOSITORY_ID
            and run["head_repository"]["id"] == REPOSITORY_ID and run["status"] == "completed"
            and run["conclusion"] == "success", f"Require a successful {workflow} run for this commit")
    return run["id"], run["run_attempt"]


def check_development_ci(repo, commit):
    run, _ = successful_run(repo, "android.yml", "main", commit)
    jobs = api(f"repos/{repo}/actions/runs/{run}/jobs?filter=latest&per_page=100")["jobs"]
    passed = {job["name"] for job in jobs if job["conclusion"] == "success"}
    require({"secrets", "verify (build)", "verify (device)"} <= passed, "Missing required Android checks")


def artifact(repo, run, attempt, commit, kind):
    name = f"{kind}-{run}-{attempt}"
    result = api(f"repos/{repo}/actions/runs/{run}/artifacts?name={name}&per_page=100")
    matches = [a for a in result["artifacts"] if a["name"] == name]
    require(len(matches) == 1 and result["total_count"] <= 100, f"Missing or ambiguous {kind} artifact")
    item = matches[0]
    source = item["workflow_run"]
    require(source["id"] == run and source["repository_id"] == source["head_repository_id"] == REPOSITORY_ID
            and source["head_sha"] == commit and item["expired"] is False
            and 0 < item["size_in_bytes"] <= MAX_ARCHIVE and re.fullmatch("sha256:[a-f0-9]{64}", item["digest"]),
            f"Invalid or expired {kind} artifact")
    return {"id": item["id"], "sha256": item["digest"][7:]}


def download(repo, item, names, dest):
    data = gh("api", f"repos/{repo}/actions/artifacts/{item['id']}/zip")
    require(sha(data) == item["sha256"], "Actions archive digest mismatch")
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        require(sorted(archive.namelist()) == sorted(names)
                and sum(i.file_size for i in archive.infolist()) <= MAX_ARCHIVE, "Unexpected archive contents")
        # Write only known basenames, never paths or permissions supplied by a ZIP.
        for name in names:
            with (dest / name).open("xb") as output:
                output.write(archive.read(name))


def build_record(repo, config, commit, run, attempt, item, unsigned):
    return {
        "repository": repo, "repository_id": REPOSITORY_ID, "workflow": BUILD,
        "tag": config["tag"], "commit": commit, "run_id": run, "attempt": attempt,
        "artifact": item, "package": PACKAGE, "version_code": config["version_code"],
        "version_name": config["version_name"], "unsigned_sha256": sha(unsigned),
    }


def verify_provenance(folder, record):
    repo, commit = record["repository"], record["commit"]
    ref = f"refs/tags/{record['tag']}"
    url = f"https://github.com/{repo}"
    identity = f"{url}/{BUILD}@{ref}"
    invocation = f"{url}/actions/runs/{record['run_id']}/attempts/{record['attempt']}"
    require((folder / "build.json").read_bytes() == encode(record), "Build record mismatch")
    results = json.loads(gh(
        "attestation", "verify", folder / UNSIGNED, "--bundle", folder / "provenance.json",
        "--repo", repo, "--cert-identity", identity, "--source-ref", ref, "--source-digest", commit,
        "--signer-digest", commit, "--deny-self-hosted-runners", "--format", "json",
    ))
    require(len(results) == 1, "Expected a single verified SLSA attestation")
    verified = results[0]["verificationResult"]
    cert = verified["signature"]["certificate"]
    # These are certificate claims, independent of strings in the workflow's predicate.
    require(cert["sourceRepositoryIdentifier"] == str(REPOSITORY_ID) and cert["buildTrigger"] == "push"
            and cert["runInvocationURI"] == invocation and cert["buildSignerURI"] == identity,
            "Attestation certificate does not identify this build attempt")
    statement = verified["statement"]
    subjects = [{"name": n, "digest": {"sha256": sha((folder / n).read_bytes())}} for n in (UNSIGNED, "build.json")]
    require(statement["predicateType"] == "https://slsa.dev/provenance/v1"
            and statement["predicate"]["runDetails"]["metadata"]["invocationId"] == invocation
            and len(statement["subject"]) == 2 and all(s in statement["subject"] for s in subjects),
            "Attestation does not cover the exact build record and APK")
