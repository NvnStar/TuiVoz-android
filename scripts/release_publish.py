"""The protected job only handles verified assets as data. It never runs a build or signer."""

import json
import os

from release_apk import is_beta, require, sha
from release_github import api, artifact, check_refs, download, gh, successful_run


def require_approval(repo, run):
    reviews = api(f"repos/{repo}/actions/runs/{run}/approvals")
    relevant = [r for r in reviews if any(e["name"] == "release" for e in r["environments"])]
    require(len(relevant) == 1 and relevant[0]["state"] == "approved" and relevant[0]["user"]["type"] == "User",
            "Explicit release environment approval required; bypasses and reruns are not accepted")


def verify_assets(release, tag, release_id, expected, published=False):
    beta = is_beta(tag)
    require(release["id"] == release_id and release["tag_name"] == tag and release["prerelease"] is beta
            and release["draft"] is not published, "Unexpected release identity or state")
    if published:
        require(release["immutable"] is True, "Published release is not immutable; investigate immediately")
    assets = release["assets"]
    require(len(assets) == len(expected) and all(a["state"] == "uploaded" for a in assets)
            and {a["name"]: a["digest"] for a in assets} == expected, "Release assets differ from approved files")


def new_draft(repo, config, commit, folder, expected):
    tag = config["tag"]
    path = f"repos/{repo}/releases"
    page = 1
    while True:
        releases = api(f"{path}?per_page=100&page={page}")
        require(all(r["tag_name"] != tag for r in releases), "Existing draft or release; inspect it manually")
        if len(releases) < 100:
            break
        page += 1
    draft = api(path, method="POST", data={
        "tag_name": tag, "target_commitish": commit, "name": f"TuiVoz for Android {tag}",
        "draft": True, "prerelease": is_beta(tag), "body": (folder / "release-notes.md").read_text(),
    })
    release_id = int(draft["id"])
    verify_assets(draft, tag, release_id, {})
    upload = f"https://uploads.github.com/repos/{repo}/releases/{release_id}/assets"
    for name, digest in expected.items():
        asset = json.loads(gh("api", f"{upload}?name={name}", "--method", "POST", "--input", folder / name,
                              "-H", "Content-Type: application/octet-stream"))
        require(asset["name"] == name and asset["digest"] == digest, "Uploaded asset digest mismatch")
    verify_assets(api(f"{path}/{release_id}"), tag, release_id, expected)
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        output.write(f"release_id={release_id}\n")


def approved_release(repo, config, candidate, folder, names, command):
    env = os.environ
    run = int(env["GITHUB_RUN_ID"])
    require_approval(repo, run)
    tag = config["tag"]
    build = candidate["build"]
    commit = build["commit"]
    source, attempt = successful_run(repo, "release-build.yml", tag, commit)
    require((source, attempt) == (build["run_id"], build["attempt"])
            and artifact(repo, source, attempt, commit, "unsigned") == build["artifact"]
            and artifact(repo, source, attempt, commit, "provenance") == candidate["provenance_artifact"],
            "Source build changed after verification")
    item = artifact(repo, run, 1, commit, "verified")
    require(item == {"id": int(env["VERIFIED_ID"]), "sha256": env["VERIFIED_DIGEST"]},
            "Approved artifact changed")
    # Re-download by immutable artifact ID on both sides of the final settings check.
    dest = folder / command
    dest.mkdir(parents=True)
    download(repo, item, [*names, "SHA256SUMS"], dest)
    expected = {n: "sha256:" + sha((dest / n).read_bytes()) for n in [*names, "SHA256SUMS"]}
    require(expected[f"TuiVoz-{tag}.apk"] == "sha256:" + candidate["signed_sha256"]
            and expected["unsigned.apk"] == "sha256:" + build["unsigned_sha256"], "Candidate changed")
    if command == "stage":
        return new_draft(repo, config, commit, dest, expected)
    require(command == "publish", "Unknown release operation")
    check_refs(repo, tag, commit)
    publish_draft(repo, tag, int(env["RELEASE_ID"]), expected)


def publish_draft(repo, tag, release_id, expected):
    path = f"repos/{repo}/releases/{release_id}"
    verify_assets(api(path), tag, release_id, expected)
    update = {"draft": False, "prerelease": is_beta(tag)}
    if update["prerelease"]:
        update["make_latest"] = "false"
    published = api(path, method="PATCH", data=update)
    verify_assets(published, tag, release_id, expected, published=True)
    verify_assets(api(path), tag, release_id, expected, published=True)
    print(f"Verified immutable release https://github.com/{repo}/releases/tag/{tag}")
