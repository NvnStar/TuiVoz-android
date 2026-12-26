"""Release entry points. Only 'sign' calls a maintainer's external signing command."""

import argparse
import base64
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

import release_github as github
from release_apk import (
    ROOT, UNSIGNED, ReleaseError, attach, check_unsigned, is_beta, policy, require, sha, verify_signed,
)
from release_github import api, encode


LICENSES = ["LICENSE", "THIRD_PARTY_NOTICES.md", "docs/licenses/Apache-2.0.txt",
            "docs/licenses/catppuccin.txt", "docs/licenses/protobuf.txt"]


def signed_name(config):
    return f"TuiVoz-{config['tag']}.apk"


def checksums(folder, names):
    return "".join(f"{sha((folder / n).read_bytes())}  {n}\n" for n in sorted(names)).encode()


def actions_context(repo, config, commit, build=False):
    env = os.environ
    ref = f"refs/tags/{config['tag']}" if build else "refs/heads/main"
    workflow = github.BUILD if build else github.PUBLISH
    require(env["GITHUB_REPOSITORY"] == repo and env["GITHUB_SHA"] == commit
            and env["GITHUB_EVENT_NAME"] == ("push" if build else "workflow_dispatch")
            and env["GITHUB_REF"] == ref and env["GITHUB_REF_PROTECTED"] == "true"
            and env["GITHUB_WORKFLOW_REF"] == f"{repo}/{workflow}@{ref}", "Untrusted workflow context")
    if not build:
        require(env["GITHUB_RUN_ATTEMPT"] == "1", "Dispatch a new candidate instead of rerunning publication")
    github.check_refs(repo, config["tag"], commit)


def package(config, folder):
    output = ROOT / "app/build/outputs/apk/release/app-release-unsigned.apk"
    folder.mkdir()
    (folder / UNSIGNED).write_bytes(check_unsigned(output, config))
    (folder / "unsigned.sha256").write_bytes(checksums(folder, [UNSIGNED]))


def fetch_unsigned(repo, config, commit, run, attempt, folder, expected=None):
    item = github.artifact(repo, run, attempt, commit, "unsigned")
    require(expected is None or item == expected, "Unsigned artifact differs from job output")
    github.download(repo, item, [UNSIGNED, "unsigned.sha256"], folder)
    require((folder / "unsigned.sha256").read_bytes() == checksums(folder, [UNSIGNED]),
            "Unsigned APK checksum mismatch")
    (folder / "unsigned.sha256").unlink()
    return github.build_record(repo, config, commit, run, attempt, item, (folder / UNSIGNED).read_bytes())


def prepare_attestation(repo, config, commit, folder):
    folder.mkdir()
    env = os.environ
    record = fetch_unsigned(repo, config, commit, int(env["GITHUB_RUN_ID"]), int(env["GITHUB_RUN_ATTEMPT"]),
                            folder, {"id": int(env["UNSIGNED_ID"]), "sha256": env["UNSIGNED_DIGEST"]})
    (folder / "build.json").write_bytes(encode(record))


def verified_build(repo, config, commit, folder, *, wait=False):
    run, attempt = github.successful_run(repo, "release-build.yml", config["tag"], commit, wait=wait)
    record = fetch_unsigned(repo, config, commit, run, attempt, folder)
    proof = github.artifact(repo, run, attempt, commit, "provenance")
    github.download(repo, proof, ["build.json", "provenance.json"], folder)
    github.verify_provenance(folder, record)
    unsigned = check_unsigned(folder / UNSIGNED, config)
    return {"build": record, "provenance_artifact": proof}, unsigned


def sign(tag, folder):
    config = policy(tag)
    require(sys.stdin.isatty() and sys.stdout.isatty() and not os.environ.get("CI"),
            "Signing requires a local interactive terminal")
    signer = shutil.which("tuivoz-sign-apk")
    require(signer and not Path(signer).resolve().is_relative_to(ROOT),
            "Configure your own tuivoz-sign-apk executable outside this checkout")

    def git(*args):
        return subprocess.check_output(["git", "--no-optional-locks", *args], cwd=ROOT,
                                       stderr=subprocess.DEVNULL, text=True).strip()

    commit = git("rev-parse", "HEAD")
    require(git("rev-parse", f"refs/tags/{tag}^{{commit}}") == commit and not git("status", "--porcelain"),
            "Use a clean checkout of the exact tag")
    repo = github.repository()
    github.check_refs(repo, tag, commit)
    candidate, unsigned = verified_build(repo, config, commit, folder, wait=True)
    github.check_refs(repo, tag, commit)
    print(f"Verified {repo} {tag} at {commit}\nUnsigned SHA-256: {sha(unsigned)}")
    print(f"Build: {candidate['build']['run_id']} attempt {candidate['build']['attempt']}")
    require(input("Type the tag to sign this APK locally: ") == tag, "Signing cancelled")
    output = folder / signed_name(config)
    env = {k: v for k, v in os.environ.items() if k not in ("GH_TOKEN", "GITHUB_TOKEN")}
    subprocess.run([Path(signer).resolve(), folder / UNSIGNED, output], cwd=folder, env=env, check=True)
    require(output.is_file() and not output.is_symlink() and (folder / UNSIGNED).read_bytes() == unsigned,
            "Expected a separate signed APK and unmodified input")
    block = verify_signed(output, unsigned, config)
    candidate["signed_sha256"] = sha(attach(unsigned, block))
    candidate["signature"] = base64.b64encode(block).decode("ascii")
    payload = {"ref": "main", "inputs": {"candidate": encode(candidate).decode()}, "return_run_details": True}
    require(len(encode(payload)) < 65535, "Signature too large for GitHub dispatch")
    print(f"Verified certificate: {config['certificate_sha256']}\nSigned SHA-256: {candidate['signed_sha256']}")
    print("Keep this digest for approval. Dispatch makes the public signature and candidate available on GitHub.")
    require(input("Type stage to request independent verification: ") == "stage", "Dispatch cancelled")
    github.check_refs(repo, tag, commit)
    result = api(f"repos/{repo}/actions/workflows/release-publish.yml/dispatches", method="POST", data=payload)
    print(f"Review https://github.com/{repo}/actions/runs/{int(result['workflow_run_id'])} before approving.")


def asset_names(config):
    return [UNSIGNED, signed_name(config), "build.json", "provenance.json", "verification.json",
            "release-notes.md", *[Path(p).name for p in LICENSES]]


def release_highlights(tag):
    path = ROOT / "release" / "notes" / f"{tag}.md"
    changes = path.read_text(encoding="utf-8").strip() if path.is_file() else ""
    return f"### What's new\n\n{changes}\n\n" if changes else ""


def verify_candidate(repo, config, candidate, folder):
    folder.mkdir()
    commit = candidate["build"]["commit"]
    expected, unsigned = verified_build(repo, config, commit, folder)
    signature = base64.b64decode(candidate["signature"], validate=True)
    output = folder / signed_name(config)
    output.write_bytes(attach(unsigned, signature))
    digest = sha(output.read_bytes())
    require(encode(candidate) == encode(dict(expected, signature=candidate["signature"], signed_sha256=digest)),
            "Dispatch does not match this build, artifact or signed APK")
    verify_signed(output, unsigned, config)
    verification = dict(expected, signed_sha256=digest, certificate_sha256=config["certificate_sha256"],
                        verification_run=int(os.environ["GITHUB_RUN_ID"]))
    (folder / "verification.json").write_bytes(encode(verification))
    for path in LICENSES:
        shutil.copyfile(ROOT / path, folder / Path(path).name)
    project = f"https://github.com/{repo}"
    files = f"{project}/blob/{commit}"
    tag = config["tag"]
    download = f"{project}/releases/download/{tag}/{output.name}"
    record = expected["build"]
    notice = "> **Beta prerelease.** Bugs may occur.\n\n" if is_beta(tag) else ""
    notes = (
        "## TuiVoz for Android\n\n"
        f"**[Download APK]({download})** · Android 8.0+\n\n"
        f"{notice}"
        f"{release_highlights(tag)}"
        "<details>\n<summary>Verification and build information</summary>\n\n"
        f"`{output.name}` · version {config['version_name']}, code {config['version_code']}\n\n"
        f"[Verify the signed APK]({files}/docs/verification.md#check-the-download-and-signer) "
        "before installing. Do not install `unsigned.apk`.\n\n"
        f"- Signed APK SHA-256: `{digest}`\n"
        f"- Signing certificate SHA-256: `{config['certificate_sha256']}`\n"
        f"- Unsigned APK SHA-256: `{sha(unsigned)}`\n"
        f"- [Source and build instructions]({project}/tree/{commit}) at `{commit}`\n"
        f"- [Build run {record['run_id']}]({project}/actions/runs/{record['run_id']}/attempts/{record['attempt']}), "
        f"attempt {record['attempt']}, artifact {record['artifact']['id']}\n\n"
        f"[Build provenance]({files}/docs/verification.md#verify-a-release-and-its-build-provenance) · "
        f"[Release files]({files}/docs/verification.md#release-files-explained) · "
        f"[License]({files}/LICENSE) · [Third-party notices]({files}/THIRD_PARTY_NOTICES.md)\n\n"
        "</details>\n"
    )
    (folder / "release-notes.md").write_text(notes)
    (folder / "SHA256SUMS").write_bytes(checksums(folder, asset_names(config)))
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        summary.write(f"Compare the signed APK SHA-256 with your local terminal before approval: `{digest}`\n\n" + notes)


def audit(tag, commit, folder):
    """Public verification also works after the temporary Actions artifacts expire."""
    config = policy(tag)
    record = json.loads((folder / "build.json").read_bytes())
    require(re.fullmatch("[a-f0-9]{40}", commit) and re.fullmatch(r"[\w-]+/TuiVoz-android", record["repository"], re.I | re.ASCII),
            "Invalid source identity")
    unsigned = (folder / UNSIGNED).read_bytes()
    expected = github.build_record(record["repository"], config, commit, record["run_id"], record["attempt"],
                                   record["artifact"], unsigned)
    github.verify_provenance(folder, expected)
    check_unsigned(folder / UNSIGNED, config)
    signed = folder / signed_name(config)
    verify_signed(signed, unsigned, config)
    report = json.loads((folder / "verification.json").read_bytes())
    require(report["build"] == expected and report["signed_sha256"] == sha(signed.read_bytes())
            and report["certificate_sha256"] == config["certificate_sha256"], "Verification record mismatch")
    require((folder / "SHA256SUMS").read_bytes() == checksums(folder, asset_names(config)), "Asset checksum mismatch")
    print(f"Verified {tag} at {commit}: signed APK {sha(signed.read_bytes())}")


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("sign").add_argument("tag")
    public = commands.add_parser("audit")
    public.add_argument("tag")
    public.add_argument("commit")
    public.add_argument("folder", type=Path)
    for command in ("preflight", "package", "attest", "verify", "stage", "publish"):
        commands.add_parser(command)
    args = parser.parse_args()
    if args.command == "audit":
        return audit(args.tag, args.commit, args.folder)
    if args.command == "sign":
        with tempfile.TemporaryDirectory(prefix="tuivoz-release-") as folder:
            return sign(args.tag, Path(folder))

    temp = Path(os.environ["RUNNER_TEMP"])
    if args.command == "package":
        return package(policy(os.environ["GITHUB_REF_NAME"]), temp / "unsigned")
    repo = github.repository()
    if args.command in ("preflight", "attest"):
        config = policy(os.environ["GITHUB_REF_NAME"])
        commit = os.environ["GITHUB_SHA"]
        actions_context(repo, config, commit, build=True)
        if args.command == "preflight":
            return github.check_development_ci(repo, commit)
        return prepare_attestation(repo, config, commit, temp / "attestation")

    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_bytes())
    candidate = json.loads(event["inputs"]["candidate"])
    config = policy(candidate["build"]["tag"])
    actions_context(repo, config, candidate["build"]["commit"])
    if args.command == "verify":
        return verify_candidate(repo, config, candidate, temp / "verified")
    from release_publish import approved_release
    approved_release(repo, config, candidate, temp / "approved", asset_names(config), args.command)


if __name__ == "__main__":
    try:
        main()
    except ReleaseError as error:
        sys.exit(f"Release stopped: {error}")
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError, IndexError,
            zipfile.BadZipFile, EOFError) as error:
        sys.exit(f"Release stopped ({type(error).__name__}). Check inputs, tools and run state before retrying.")
