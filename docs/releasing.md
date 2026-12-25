# Maintainer releases

**Release automation is disabled until the [release policy](../release/policy.json) contains the trusted public certificate fingerprint.** The first planned prerelease is `v1.0.0-beta.1`. Resolve the [artwork permissions](../THIRD_PARTY_NOTICES.md#theme-artwork-and-forum-content) before pushing a release tag, including a beta.

## One-time setup

1. Review and protect `main`. Require review of changes to the build, wrappers, dependencies, release policy, scripts and workflows. Restrict creation of `v*` tags to trusted maintainers and prevent updates and deletion. The workflows check for protected refs and the current `main` commit. Protection settings determine who can create those refs.
2. Enable [immutable releases](https://docs.github.com/en/code-security/supply-chain-security/understanding-your-software-supply-chain/immutable-releases). Limit release writers, prevent concurrent draft edits and keep this setting enabled. The release API cannot atomically check settings, assets and publication in a single request.
3. Create a [GitHub environment](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments) named `release`, restricted to the `main` branch. Require a human reviewer, disable bypass and use a separate reviewer where available. The workflow checks the approval history even if someone bypasses the environment gate.
4. Set `RELEASE_SETTINGS_READER` **only in that environment** to a fine-grained, expiring credential restricted to this repository with **Administration: read** and the automatic metadata permission. GitHub requires this permission to read the immutable-releases setting. Only the two settings checks use it. The job uses its short-lived GitHub Actions token for release uploads and publication. Never add Android signing material to GitHub.
5. Allow the pinned Actions and GitHub-hosted Linux runners. Keep Actions artifact retention at least 14 days. Only the provenance job needs `id-token: write` and `attestations: write`; only the approved publication job needs `contents: write`. The scripts check the public repository's numeric ID so forks cannot issue official releases.

### Local signing environment

Use a trusted Linux x86-64 shell with Bash, Git, Python 3.10+, JDK 17, `ANDROID_HOME` with Build Tools 35.0.0, and the official [GitHub CLI 2.108.0](https://github.com/cli/cli/releases/tag/v2.108.0) Linux amd64 binary on `PATH`. The CLI executable digest is pinned in [release_github.py](../scripts/release_github.py); CI also checks the [archive checksum](../scripts/install-release-gh.sh). Authenticate locally with repository read access and Actions write access for dispatch. The Git identity used to push tags needs separate permission to create protected tags.

Provide a private executable named `tuivoz-sign-apk` on `PATH` outside this checkout. It receives exactly two absolute paths: the verified unsigned APK (`$1`) and the new signed APK (`$2`). It runs in a temporary directory. Keep all signing configuration under your own control and let [apksigner](https://developer.android.com/tools/apksigner) prompt for passwords directly in your terminal. Never put passwords in arguments, files in this repository, shell history or CI logs.

The final command in that private Bash helper should use these flags. `signer_options` represents the helper's own Bash array of non-password signer options. The repository has no implementation of this private part.

```bash
exec "$ANDROID_HOME/build-tools/35.0.0/apksigner" sign "${signer_options[@]}" \
  --v1-signing-enabled false --v2-signing-enabled true \
  --v3-signing-enabled true --v4-signing-enabled false \
  --alignment-preserved true --debuggable-apk-permitted false \
  --out "$2" "$1"
```

Do not rebuild, realign, repack or modify the input. This format supports one certificate, v2 and v3 signatures, and up to 40 KiB of public signing block data. Key rotation and additional signing schemes need a separate review. The certificate, including its subject fields, will be public.

## Release a version

Use `vMAJOR.MINOR.PATCH-beta.N` for a beta, with `N` starting at 1 and no leading zeros. Its Android version name must match the full tag without `v`. The workflow marks the draft and publication as a GitHub prerelease and keeps it out of Latest. For a stable `vMAJOR.MINOR.PATCH` tag, the Android version name may omit a zero patch.

Use a higher Android version code for every update, including the first stable build after a beta. For example, use code `1` for `1.0.0-beta.1`, `2` for `1.0.0-beta.2` and `3` for `1.0.0` if all three ship. Publish stable builds under a new tag; leave previous releases intact.

1. In a reviewed change, set `tag` to the approved tag, `version_name` and `version_code` to the exact [APK values](../app/build.gradle.kts), and `certificate_sha256` to the independently confirmed, lowercase 64-digit public certificate fingerprint. Check the licenses and corresponding source for this revision.
2. Wait for all three [Android checks](testing.md#local-checks-and-ci) on the `main` push to pass. From a clean checkout of that exact commit, review the commit and create the approved tag locally. Keep `main` at this revision until publication finishes. The commands below illustrate the first beta.

```sh
git tag -a v1.0.0-beta.1 -m "TuiVoz for Android v1.0.0-beta.1" HEAD
git push origin refs/tags/v1.0.0-beta.1
```

3. Run the signing script. It waits for [Unsigned Android release](../.github/workflows/release-build.yml) to finish. The workflow uses a fresh Gradle home, checks the APK and uploads the unsigned file and checksum. On a separate runner it checks the archive digest and issues one SLSA attestation covering both `unsigned.apk` and `build.json`. The build record binds the repository, tag, commit, workflow, run, attempt, artifact ID and archive digest. These temporary artifacts expire after 14 days.

```sh
./scripts/sign-release.sh v1.0.0-beta.1
```

4. Check the displayed commit and unsigned SHA-256 before typing the tag. The script verifies the signed provenance, Android manifest, package, version, alignment and unsigned state **before** invoking your helper. It checks the resulting APK against the original bytes and the trusted certificate, including the Android 8 fallback. Save the signed SHA-256 for review.
5. Type `stage` only when ready to share the candidate. The dispatch contains build identifiers, digests and the public APK signing block. **Anyone with access to these data can reconstruct the signed APK before release approval.** The script removes its temporary files on exit.
6. Open the [verification workflow](../.github/workflows/release-publish.yml) run printed by the script. It fetches the original artifacts independently, checks provenance again, reconstructs the APK, requires the exact signed digest and verifies the Android signatures. Compare the summary with the local commit, fingerprint and signed digest. Review the `verified-…` archive, release notes and source. Reject discrepancies. The archive expires after seven days.
7. Explicitly approve the `release` deployment in GitHub. The protected job rechecks the run, tag, artifacts and repository settings, creates a new draft and verifies each uploaded asset. It checks the settings and draft again, publishes that exact draft, then checks immutability and asset digests. The release notes and verification evidence are separate assets because the release description remains editable. Complete the [public checks](verification.md) from an independent environment.

## If a check fails

- Stop on a mismatched fingerprint, checksum, manifest, tag, provenance or approval. Keep the original files and logs for review without sharing private data. Do not bypass the failing check.
- Before signing, a failed unsigned build can be retried by rerunning **all** jobs of the original tag run. Each attempt gets separate artifacts. Re-verify and sign the current attempt. Publication reruns are rejected; a new dispatch needs a new approval.
- After a failed or interrupted dispatch, check Actions before attempting it again. After a draft or publication error, check the Releases page and the exact assets first. The workflow never reuses or deletes an existing draft. A failed final check can mean a release is already public. Investigate immediately and use a new reviewed version for corrections to an immutable release.
- Never move a published tag. If `main` advanced, start with a fresh reviewed version and tag.
