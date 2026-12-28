"""Offline regression tests. No GitHub account, Android SDK or signing credentials required."""

import base64
import io
import json
import os
import struct
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import release
import release_apk as apk
import release_github as github
import release_publish as publish
from release_apk import ReleaseError, sha


REPO = "example/TuiVoz-android"
TAG = "v1.0.0"
COMMIT = "a" * 40
CONFIG = {"tag": TAG, "version_name": "1.0", "version_code": 1, "certificate_sha256": "b" * 64}
BETA = CONFIG | {"tag": "v1.0.0-beta.1", "version_name": "1.0.0-beta.1"}


def archive(files):
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w") as z:
        for name, data in files.items():
            z.writestr(name, data)
    return output.getvalue()


def block(*kinds):
    pairs = b"".join(struct.pack("<QI", 5, kind) + b"\0" for kind in kinds)
    size = struct.pack("<Q", len(pairs) + 24)
    return size + pairs + size + apk.MAGIC


class ReleaseChecks(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.unsigned = archive({"classes.dex": b"fixture"})
        self.block = block(0x7109871A, 0xF05368C0, 0x42726577)

    def test_policy_requires_reviewed_version_and_public_certificate(self):
        with patch.object(apk, "ROOT", self.folder):
            (self.folder / "release").mkdir()
            policy = self.folder / "release/policy.json"
            policy.write_bytes(github.encode(CONFIG))
            self.assertEqual(apk.policy(TAG), CONFIG)
            for tag in ["v1.0", "v1.0.1", "v1.0.0/other", "v01.0.0"]:
                with self.assertRaises(ReleaseError):
                    apk.policy(tag)
            for change in [{"tag": None}, {"certificate_sha256": None}, {"version_name": "2.0"}]:
                policy.write_bytes(github.encode(CONFIG | change))
                with self.assertRaises(ReleaseError):
                    apk.policy(TAG)

    def test_beta_requires_exact_tag_version_and_certificate(self):
        with patch.object(apk, "ROOT", self.folder):
            (self.folder / "release").mkdir()
            policy = self.folder / "release/policy.json"
            for tag in [BETA["tag"], "v0.10.12-beta.20", "v1.0.0"]:
                config = CONFIG | {"tag": tag, "version_name": tag[1:]}
                policy.write_bytes(github.encode(config))
                self.assertEqual(apk.policy(tag), config)
            for tag in ["v1.0-beta.1", "v01.0.0-beta.1", "v1.0.0-beta", "v1.0.0-beta.0",
                        "v1.0.0-beta.01", "v1.0.0-beta.1.0", "v1.0.0-rc.1", "v1.0.0-beta.1+build"]:
                policy.write_bytes(github.encode(CONFIG | {"tag": tag, "version_name": tag[1:]}))
                with self.subTest(tag=tag), self.assertRaises(ReleaseError):
                    apk.policy(tag)
            for change in [{"tag": TAG}, {"version_name": "1.0.0"}, {"version_name": "1.0-beta.1"},
                           {"version_name": "1.0.0-beta.2"}, {"certificate_sha256": None}]:
                policy.write_bytes(github.encode(BETA | change))
                with self.subTest(change=change), self.assertRaises(ReleaseError):
                    apk.policy(BETA["tag"])

    def test_block_copy_preserves_the_entire_unsigned_zip(self):
        signed = apk.attach(self.unsigned, self.block)
        self.assertEqual(apk.signing_block(signed), self.block)
        self.assertEqual(apk.attach(self.unsigned, apk.signing_block(signed)), signed)
        with zipfile.ZipFile(io.BytesIO(signed)) as z:
            self.assertEqual(z.read("classes.dex"), b"fixture")
        path = self.folder / "signed.apk"
        path.write_bytes(signed.replace(b"fixture", b"changed"))
        with self.assertRaisesRegex(ReleaseError, "differs"):
            apk.verify_signed(path, self.unsigned, CONFIG)

    def test_unknown_or_malformed_signing_metadata_is_rejected(self):
        for invalid in [self.block[1:], block(0x7109871A), block(0x7109871A, 0xF05368C0, 123),
                        self.block[:-25] + b"x" + self.block[-24:]]:
            with self.assertRaises(ReleaseError):
                apk.attach(self.unsigned, invalid)
        with self.assertRaises(ReleaseError):
            apk.attach(self.unsigned + b"trailing", self.block)

    def test_older_android_must_see_the_same_certificate(self):
        path = self.folder / "signed.apk"
        path.write_bytes(apk.attach(self.unsigned, self.block))
        report = ("Verified using v2 scheme (APK Signature Scheme v2): true\n"
                  "Verified using v3 scheme (APK Signature Scheme v3): true\nNumber of signers: 1\n"
                  f"Signer #1 certificate SHA-256 digest: {CONFIG['certificate_sha256']}\n")
        with patch.object(apk, "android", side_effect=["", report, report.replace("b" * 64, "c" * 64)]):
            with self.assertRaisesRegex(ReleaseError, "certificate"):
                apk.verify_signed(path, self.unsigned, CONFIG)

    def test_archives_require_exact_digest_and_member_list(self):
        data = archive({"unsigned.apk": self.unsigned, "../unexpected": b"extra"})
        with patch.object(github, "gh", return_value=data):
            for digest in [sha(data), sha(self.unsigned)]:
                with self.assertRaises(ReleaseError):
                    github.download(REPO, {"id": 42, "sha256": digest}, ["unsigned.apk"], self.folder)
        self.assertEqual(list(self.folder.iterdir()), [])

    def test_local_release_tools_accept_a_distro_github_cli(self):
        executable = self.folder / "gh"
        executable.write_bytes(b"distro CLI binary")
        result = subprocess.CompletedProcess([], 0, stdout=b"verified")
        with patch.dict(os.environ, {}, clear=True), patch.object(github.shutil, "which", return_value=str(executable)), \
                patch.object(github.subprocess, "run", return_value=result) as run:
            self.assertEqual(github.gh("attestation", "verify"), b"verified")
        self.assertEqual(run.call_args.args[0], [str(executable), "attestation", "verify"])

    def test_github_actions_still_requires_the_pinned_cli(self):
        executable = self.folder / "gh"
        executable.write_bytes(b"different CLI binary")
        result = subprocess.CompletedProcess([], 0, stdout=b"verified")
        with patch.dict(os.environ, {"GITHUB_ACTIONS": "true"}, clear=True), \
                patch.object(github.shutil, "which", return_value=str(executable)), \
                patch.object(github.subprocess, "run", return_value=result) as run:
            with self.assertRaisesRegex(ReleaseError, "pinned GitHub CLI"):
                github.gh("api", "user")
            run.assert_not_called()
            with patch.object(github, "GH_SHA256", sha(executable.read_bytes())):
                self.assertEqual(github.gh("api", "user"), b"verified")

    def test_tag_and_branch_must_still_point_at_the_approved_commit(self):
        main = {"protected": True, "commit": {"sha": COMMIT}}
        tag = {"object": {"type": "tag", "sha": "c" * 40}}
        annotated = {"tag": TAG, "object": {"type": "commit", "sha": COMMIT}}
        with patch.object(github, "api", side_effect=[main, tag, annotated]):
            github.check_refs(REPO, TAG, COMMIT)
        for responses in [[main | {"protected": False}], [main, {"object": {"type": "commit", "sha": "d" * 40}}]]:
            with patch.object(github, "api", side_effect=responses), self.assertRaises(ReleaseError):
                github.check_refs(REPO, TAG, COMMIT)

    def test_ambiguous_or_unsuccessful_workflow_is_rejected(self):
        source = {"id": github.REPOSITORY_ID}
        run = {"path": github.BUILD, "head_branch": TAG, "event": "push", "head_sha": COMMIT,
               "repository": source, "head_repository": source, "status": "completed", "conclusion": "success",
               "id": 101, "run_attempt": 2}
        for runs in [[], [run, run], [run | {"conclusion": "failure"}], [run | {"head_repository": {"id": 1}}]]:
            with patch.object(github, "api", return_value={"total_count": len(runs), "workflow_runs": runs}):
                with self.assertRaises(ReleaseError):
                    github.successful_run(REPO, "release-build.yml", TAG, COMMIT)

    def test_local_wait_handles_a_new_tag_and_stops_at_a_successful_attempt(self):
        source = {"id": github.REPOSITORY_ID}
        run = {"path": github.BUILD, "head_branch": TAG, "event": "push", "head_sha": COMMIT,
               "repository": source, "head_repository": source, "status": "completed", "conclusion": "success",
               "id": 101, "run_attempt": 2}
        states = [[], [run | {"status": "queued"}], [run]]
        responses = [{"total_count": len(runs), "workflow_runs": runs} for runs in states]
        with patch.object(github, "api", side_effect=responses), patch.object(github.time, "sleep") as pause, \
                patch("builtins.print"):
            self.assertEqual(github.successful_run(REPO, "release-build.yml", TAG, COMMIT, wait=True), (101, 2))
            self.assertEqual(pause.call_count, 2)

    def test_dispatch_cannot_select_another_attempt_or_substitute_an_apk(self):
        record = github.build_record(REPO, CONFIG, COMMIT, 101, 2, {"id": 42, "sha256": "c" * 64}, self.unsigned)
        evidence = {"build": record, "provenance_artifact": {"id": 43, "sha256": "d" * 64}}
        candidate = evidence | {"signature": base64.b64encode(self.block).decode(),
                                "signed_sha256": sha(apk.attach(self.unsigned, self.block))}
        changes = [{"build": record | {"attempt": 1}}, {"provenance_artifact": {"id": 44}},
                   {"signed_sha256": "e" * 64}, {"extra": "unexpected"}]
        with patch.object(release, "verified_build", return_value=(evidence, self.unsigned)):
            for index, change in enumerate(changes):
                with self.assertRaisesRegex(ReleaseError, "Dispatch"):
                    release.verify_candidate(REPO, CONFIG, candidate | change, self.folder / str(index))

    def test_provenance_binds_both_subjects_and_certificate_to_the_run_attempt(self):
        record = github.build_record(REPO, CONFIG, COMMIT, 101, 2, {"id": 42, "sha256": "c" * 64}, self.unsigned)
        files = {"unsigned.apk": self.unsigned, "build.json": github.encode(record)}
        for name, data in files.items():
            (self.folder / name).write_bytes(data)
        invocation = f"https://github.com/{REPO}/actions/runs/101/attempts/2"
        cert = {"sourceRepositoryIdentifier": str(github.REPOSITORY_ID), "buildTrigger": "push",
                "runInvocationURI": invocation, "buildSignerURI": f"https://github.com/{REPO}/{github.BUILD}@refs/tags/{TAG}"}
        subjects = [{"name": n, "digest": {"sha256": sha(d)}} for n, d in files.items()]
        statement = {"predicateType": "https://slsa.dev/provenance/v1", "subject": subjects,
                     "predicate": {"runDetails": {"metadata": {"invocationId": invocation}}}}

        def result():
            return json.dumps([{"verificationResult": {"signature": {"certificate": cert}, "statement": statement}}])

        with patch.object(github, "gh", return_value=result()) as cli:
            github.verify_provenance(self.folder, record)
            self.assertIn("--deny-self-hosted-runners", cli.call_args.args)
            self.assertIn(f"refs/tags/{TAG}", cli.call_args.args)
            self.assertIn(COMMIT, cli.call_args.args)
        for change in [{"runInvocationURI": invocation[:-1] + "1"}, {"sourceRepositoryIdentifier": "1"},
                       {"buildTrigger": "pull_request"}, {"buildSignerURI": "other"}]:
            with patch.dict(cert, change), patch.object(github, "gh", return_value=result()), self.assertRaises(ReleaseError):
                github.verify_provenance(self.folder, record)
        subjects.pop()
        with patch.object(github, "gh", return_value=result()), self.assertRaises(ReleaseError):
            github.verify_provenance(self.folder, record)

    def test_missing_approval_or_rerun_cannot_publish(self):
        approval = {"state": "approved", "user": {"type": "User"}, "environments": [{"name": "release"}]}
        for reviews in [[], [approval | {"state": "rejected"}], [approval | {"environments": []}]]:
            with patch.object(publish, "api", return_value=reviews), self.assertRaises(ReleaseError):
                publish.require_approval(REPO, 20)
        context = dict(GITHUB_REPOSITORY=REPO, GITHUB_SHA=COMMIT, GITHUB_EVENT_NAME="workflow_dispatch",
                       GITHUB_REF="refs/heads/main", GITHUB_REF_PROTECTED="true", GITHUB_RUN_ATTEMPT="2",
                       GITHUB_WORKFLOW_REF=f"{REPO}/{github.PUBLISH}@refs/heads/main")
        with patch.dict(os.environ, context), self.assertRaisesRegex(ReleaseError, "rerunning"):
            release.actions_context(REPO, CONFIG, COMMIT)

    def test_highlights_only_appear_for_the_matching_tag_with_content(self):
        notes = self.folder / "release" / "notes"
        notes.mkdir(parents=True)
        with patch.object(release, "ROOT", self.folder):
            (notes / f"{TAG}.md").write_text("\n- Improved scrolling.\n")
            self.assertEqual(release.release_highlights(TAG), "### What's new\n\n- Improved scrolling.\n\n")
            self.assertEqual(release.release_highlights(BETA["tag"]), "")
            (notes / f"{TAG}.md").write_text(" \n")
            self.assertEqual(release.release_highlights(TAG), "")

    def test_beta_notice_and_version_in_verified_notes_and_approval_summary(self):
        artifact = {"id": 42, "sha256": "c" * 64}

        def fetch(repo, config, commit, folder):
            record = github.build_record(repo, config, commit, 101, 2, artifact, self.unsigned)
            (folder / apk.UNSIGNED).write_bytes(self.unsigned)
            (folder / "build.json").write_bytes(github.encode(record))
            (folder / "provenance.json").write_text("{}")
            return {"build": record}, self.unsigned

        for config, beta in [(BETA, True), (CONFIG, False)]:
            tag = config["tag"]
            summary = self.folder / f"{tag}.md"
            dest = self.folder / tag
            candidate = {"build": github.build_record(REPO, config, COMMIT, 101, 2, artifact, self.unsigned),
                         "signature": base64.b64encode(self.block).decode(),
                         "signed_sha256": sha(apk.attach(self.unsigned, self.block))}
            highlights = "### What's new\n\n- Improved scrolling.\n\n" if beta else ""
            with patch.dict(os.environ, GITHUB_RUN_ID="102", GITHUB_STEP_SUMMARY=str(summary)), \
                    patch.object(release, "release_highlights", return_value=highlights), \
                    patch.object(release, "verified_build", side_effect=fetch), patch.object(release, "verify_signed"):
                release.verify_candidate(REPO, config, candidate, dest)
            notes = (dest / "release-notes.md").read_text()
            approval = summary.read_text()
            self.assertIn(notes, approval)
            self.assertIn(candidate["signed_sha256"], approval.split("<details>")[0])
            visible, details = notes.split("<details>\n<summary>Verification and build information</summary>\n\n")
            self.assertTrue(details.endswith("\n\n</details>\n"))
            project = f"https://github.com/{REPO}"
            filename = f"TuiVoz-{tag}.apk"
            self.assertIn(f"[Download APK]({project}/releases/download/{tag}/{filename})", visible)
            self.assertIn("Android 8.0+", visible)
            self.assertEqual("Beta prerelease" in visible, beta)
            self.assertEqual("What's new" in visible, bool(highlights))
            self.assertNotIn("unsigned.apk", visible)
            self.assertIn("Do not install `unsigned.apk`", details)
            self.assertIn(f"{project}/blob/{COMMIT}/docs/verification.md#release-files-explained", details)
            self.assertIn(f"{project}/actions/runs/101/attempts/2", details)
            for value in (candidate["signed_sha256"], config["certificate_sha256"], sha(self.unsigned), COMMIT):
                self.assertNotIn(value, visible)
                self.assertIn(f"`{value}`", details)
            self.assertIn(f"version {config['version_name']}, code {config['version_code']}", details)

    def test_beta_and_stable_release_flags_from_draft_through_publication(self):
        (self.folder / "release-notes.md").write_text("Release notes")
        for config, beta in [(BETA, True), (CONFIG, False)]:
            tag = config["tag"]
            draft = {"id": 8, "tag_name": tag, "draft": True, "prerelease": beta, "assets": []}
            published = draft | {"draft": False, "immutable": True}
            with patch.dict(os.environ, GITHUB_OUTPUT=str(self.folder / "output")), \
                    patch.object(publish, "api", side_effect=[[], draft, draft]) as api:
                publish.new_draft(REPO, config, COMMIT, self.folder, {})
                self.assertIs(api.call_args_list[1].kwargs["data"]["prerelease"], beta)
            with patch.object(publish, "api", side_effect=[draft, published, published]) as api, \
                    patch("builtins.print"):
                publish.publish_draft(REPO, tag, 8, {})
                update = {"draft": False, "prerelease": beta}
                if beta:
                    update["make_latest"] = "false"
                api.assert_any_call(f"repos/{REPO}/releases/8", method="PATCH", data=update)
            for index in range(3):
                responses = [draft, published, published]
                responses[index] = responses[index] | {"prerelease": not beta}
                with patch.object(publish, "api", side_effect=responses) as api, self.assertRaises(ReleaseError):
                    publish.publish_draft(REPO, tag, 8, {})
                self.assertEqual(api.call_count, index + 1)

    def test_never_reuse_an_existing_draft_or_accept_substituted_assets(self):
        asset = {"name": "test.apk", "digest": "sha256:" + "e" * 64, "state": "uploaded"}
        draft = {"id": 8, "tag_name": TAG, "draft": True, "prerelease": False, "assets": [asset]}
        expected = {"test.apk": asset["digest"]}
        with patch.object(publish, "api", return_value=[draft]) as api, self.assertRaises(ReleaseError):
            publish.new_draft(REPO, CONFIG, COMMIT, self.folder, expected)
        self.assertEqual(api.call_count, 1)
        for change in [{"id": 9}, {"assets": []}, {"assets": [asset, asset]}, {"assets": [asset | {"digest": "other"}]}]:
            with self.assertRaises(ReleaseError):
                publish.verify_assets(draft | change, TAG, 8, expected)
        with self.assertRaisesRegex(ReleaseError, "immutable"):
            publish.verify_assets(draft | {"draft": False, "immutable": False}, TAG, 8, expected, published=True)


if __name__ == "__main__":
    unittest.main()
