# Maintainer releases

For installation and download checks, see [APK verification](verification.md). This guide covers publishing a beta or stable release from `NvnStar/TuiVoz-android`.

| When | Where to start |
| --- | --- |
| Setting up a repository or signing machine | [Repository protections](#repository-protections) · [Local signing](#local-signing-environment) |
| Preparing a version | [Version policy](#release-a-version) · [Tag the reviewed commit](#2-tag-the-reviewed-commit) |
| Signing and publishing | [Sign locally](#3-verify-and-sign-the-ci-build) · [Review](#4-stage-and-review-the-candidate) · [Approve](#5-approve-and-verify-publication) |
| A check failed or publication stopped | [Recovery instructions](#if-a-check-fails) |

**Before tagging any release, including a beta, resolve the [artwork permissions](../THIRD_PARTY_NOTICES.md#theme-artwork-and-forum-content).**

## One-time setup

### Repository protections

1. Review and protect `main`. Require review of changes to the build, wrappers, dependencies, release policy, scripts and workflows. Restrict creation of `v*` tags to trusted maintainers and prevent updates and deletion. The workflows check for protected refs and the current `main` commit. Protection settings determine who can create those refs.
2. Enable [immutable releases](https://docs.github.com/en/code-security/supply-chain-security/understanding-your-software-supply-chain/immutable-releases). Limit release writers, prevent concurrent draft edits and keep this setting enabled. The release API cannot atomically check settings, assets and publication in a single request.
3. Create a [GitHub environment](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments) named `release`, restricted to the `main` branch. Require a human reviewer, disable bypass and use a separate reviewer where available. The workflow checks the approval history even if someone bypasses the environment gate.
4. Set `RELEASE_SETTINGS_READER` **only in that environment** to a fine-grained, expiring credential restricted to this repository with **Administration: read** and the automatic metadata permission. GitHub requires this permission to read the immutable-releases setting. Only the two settings checks use it. The job uses its short-lived GitHub Actions token for release uploads and publication. Never add Android signing material to GitHub.
5. Allow the pinned Actions and GitHub-hosted Linux runners. Keep Actions artifact retention at least 14 days. Only the provenance job needs `id-token: write` and `attestations: write`; only the approved publication job needs `contents: write`. The scripts check the public repository's numeric ID so forks cannot issue official releases.

### Local signing environment

- **Tools:** Trusted Linux x86-64 machine, Bash, Git, Python 3.10+, JDK 17 and `ANDROID_HOME` with Build Tools 35.0.0.
- **GitHub CLI:** Put the official Linux amd64 binary pinned in the [CI installer](../scripts/install-release-gh.sh) on `PATH`. Compare `sha256sum "$(command -v gh)"` with `GH_SHA256` in [release_github.py](../scripts/release_github.py). Distribution packages can have a different digest for the same version.
- **Access:** Authenticate locally with repository read access and Actions write access for dispatch. The Git identity used to push tags needs separate permission to create protected tags.

#### Private signing helper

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

### 1. Review the version and certificate

| Channel | Tag | Android version name | GitHub release |
| --- | --- | --- | --- |
| Beta | `vMAJOR.MINOR.PATCH-beta.N` | Full tag without `v`; `N` starts at 1, no leading zeros | Prerelease in draft and on publication, excluded from Latest |
| Stable | `vMAJOR.MINOR.PATCH` | Tag without `v`; a zero patch may be omitted | Stable release |

Increase the Android version code for every update, including the first stable build after a beta. Publish each build under a new tag and leave previous releases intact.

In a reviewed change, update the [release policy](../release/policy.json):

- Set `tag` to the approved new tag and match `version_name` and `version_code` to the [app build script](../app/build.gradle.kts).
- Check `certificate_sha256` against the independently confirmed public certificate fingerprint (64 lowercase hexadecimal digits). Keep the same signing identity for updates.
- Review the licenses, notices and corresponding source for this revision.

**Optional release highlights:** Add short Markdown bullets to `release/notes/<tag>.md` using the full tag, including `v`. The workflow adds the **What's new** heading when the file has content. Omit the file to skip that section. The download link, beta notice and collapsible verification details are generated automatically.

### 2. Tag the reviewed commit

Wait for all three [Android checks](testing.md#local-checks-and-ci) to pass on the exact `main` push. Review the commit from a clean checkout. **Keep `main` at this revision until publication finishes.**

Run from the repository root in Bash. Read the proposed tag from the policy and check it against the reviewed change.

```bash
tag=$(python3 -c 'import json; print(json.load(open("release/policy.json"))["tag"])')
printf 'Proposed tag: %s\n' "$tag"
git status --short --branch
git log -1 --format='%H %s'
```

Only after confirming a new tag, a clean checkout and the expected commit, run in the same shell:

```bash
git tag -a "$tag" -m "TuiVoz for Android $tag" HEAD && git push origin "refs/tags/$tag"
```

### 3. Verify and sign the CI build

The tag starts [Unsigned Android release](../.github/workflows/release-build.yml). It uses a fresh Gradle home, checks the APK and uploads the unsigned file and checksum. A separate runner checks the archive digest and issues a SLSA attestation covering `unsigned.apk` and `build.json`. The build record identifies the repository, tag, commit, workflow, run, attempt, artifact ID and archive digest. The artifacts expire after **14 days**.

Run the signing script in your trusted local terminal. It waits for the build and checks provenance, manifest, package, version, alignment and unsigned state before invoking the helper.

```sh
./scripts/sign-release.sh "$tag"
```

At the first prompt, compare the commit, build attempt and unsigned SHA-256 with the reviewed build. For a reproducibility check before publication, follow the [unsigned build instructions](verification.md#compare-the-unsigned-build) through `:app:assembleRelease` on a separate machine. Compare `sha256sum app/build/outputs/apk/release/app-release-unsigned.apk` with the displayed digest. Type the exact tag to sign locally.

The script checks the signed APK against the original bytes and trusted certificate, including the Android 8 fallback. **Save the commit, both APK digests and the certificate fingerprint** for the approval review.

### 4. Stage and review the candidate

Type `stage` only when ready to share the candidate. The dispatch sends build identifiers, digests and the public APK signing block. **Anyone with those data and the unsigned APK can reconstruct the signed APK before approval.** The script removes temporary files on exit.

Open the [verification workflow](../.github/workflows/release-publish.yml) run printed by the script. It independently fetches the original artifacts, checks provenance, reconstructs the APK and verifies the signed digest and Android signatures.

Before approving, check all three:

- [ ] The `verify` job passed on the expected commit and `publish` is waiting for review.
- [ ] The summary matches the local commit, both APK digests and the signing certificate fingerprint.
- [ ] The `verified-…` archive matches the summary's archive ID and SHA-256. Review the [files](verification.md#release-files-explained), release notes and linked source. The archive expires after **seven days**.

### 5. Approve and verify publication

Explicitly approve the `release` deployment in GitHub. This authorizes publication. The protected job rechecks the run, tag, artifacts and repository settings, creates a fresh draft and verifies every upload. It rechecks the settings and draft, publishes that draft, then checks immutability and asset digests.

Run the [public release checks](verification.md#verify-a-release-and-its-build-provenance) from an independent environment. Compare the published APK digest with the one saved at signing. The release description remains editable, so `release-notes.md` preserves the approved text as an immutable asset.

## If a check fails

- Stop on a mismatched fingerprint, checksum, manifest, tag, provenance or approval. Keep the original files and logs for review without sharing private data. Do not bypass the failing check.
- Before signing, a failed unsigned build can be retried by rerunning **all** jobs of the original tag run. Each attempt gets separate artifacts. Re-verify and sign the current attempt. Publication reruns are rejected; a new dispatch needs a new approval.
- After a failed or interrupted dispatch, check Actions before attempting it again. After a draft or publication error, check the Releases page and the exact assets first. The workflow never reuses or deletes an existing draft. A failed final check can mean a release is already public. Investigate immediately and use a new reviewed version for corrections to an immutable release.
- Never move a published tag. If `main` advanced, start with a fresh reviewed version and tag.
