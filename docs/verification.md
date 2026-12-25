# Check an APK before installing

This project has not published an official APK or a trusted signing certificate fingerprint yet. The checks below let you inspect a file. Until you have a trusted fingerprint, you cannot identify an APK as an official build.

## Check the download and signer

Use the signed APK for the intended version from this repository's **Releases** page. You need the expected SHA-256 checksum for that exact file and the publisher's **signing certificate SHA-256 fingerprint**. Confirm the fingerprint through an independent trusted source, such as a previously verified release using the same signing key.

On Linux with Android SDK Build Tools 35.0.0 installed, set `apk` to the downloaded file:

```sh
apk='downloaded.apk'
sha256sum -- "$apk"
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs "$apk"
```

1. Compare the first command's output with the **APK checksum** for that version. This value changes with the file.
2. Require `apksigner` to exit successfully, both v2 and v3 to verify, and exactly one signer.
3. Compare **Signer #1 certificate SHA-256 digest** with the trusted certificate fingerprint. The file checksum and the certificate fingerprint are different values. Stop if a check fails, a signer is unexpected or the fingerprint is unavailable.

## Check the package and version

With [Android SDK Command-Line Tools](https://developer.android.com/tools/apkanalyzer) on your `PATH`, run:

```sh
apkanalyzer manifest application-id "$apk"
apkanalyzer manifest version-name "$apk"
apkanalyzer manifest version-code "$apk"
apkanalyzer manifest debuggable "$apk"
```

Expect `vn.tuivoz.app`, the advertised version name and code, and `false` for debuggable. If Android rejects an update, keep the installed app and investigate before uninstalling. Uninstalling removes local drafts.

## Verify a release and its build provenance

The following steps apply to releases made with the [maintainer workflow](releasing.md). Use a trusted checkout of the public repository at the intended tag. Review the tag's commit and the fingerprint in [release/policy.json](../release/policy.json) against independent trusted information. The tag below is an example.

With the official [GitHub CLI 2.108.0](https://github.com/cli/cli/releases/tag/v2.108.0) Linux amd64 binary, run from the repository root in Bash. Stop on any failure.

```bash
set -euo pipefail
tag=v1.0.0-beta.1
commit=$(git rev-parse "refs/tags/$tag^{commit}")
test "$(git rev-parse HEAD)" = "$commit"
repo=$(gh repo view --json nameWithOwner --jq .nameWithOwner)
downloads=$(mktemp -d)
case "$tag" in
  *-beta.*) prerelease=true ;;
  *) prerelease=false ;;
esac
test "$(gh release view "$tag" --repo "$repo" --json isPrerelease --jq .isPrerelease)" = "$prerelease"
gh release verify "$tag" --repo "$repo"
gh release download "$tag" --repo "$repo" --dir "$downloads"
for file in "$downloads"/*; do
  gh release verify-asset "$tag" "$file" --repo "$repo"
done
python3 -EsB scripts/release.py audit "$tag" "$commit" "$downloads"
```

The audit checks all expected asset checksums, the exact workflow and tag, the commit and GitHub-hosted build attempt, and the two attested subjects: `unsigned.apk` and `build.json`. It checks the manifest, copies the public signature onto the unsigned bytes, requires an exact match with `TuiVoz-<tag>.apk` and verifies the signer for both current and older Android devices. The archived bundle works after temporary Actions artifacts expire. Install only the signed file.

To inspect provenance separately from the project scripts, use the same variables:

```bash
gh attestation verify "$downloads/unsigned.apk" --repo "$repo" \
  --bundle "$downloads/provenance.json" --deny-self-hosted-runners \
  --cert-identity "https://github.com/$repo/.github/workflows/release-build.yml@refs/tags/$tag" \
  --source-ref "refs/tags/$tag" --source-digest "$commit" --signer-digest "$commit" --format json
sha256sum "$downloads/unsigned.apk" "$downloads/build.json"
```

Compare both hashes with `verificationResult.statement.subject`. Match `verificationResult.signature.certificate.runInvocationURI` to the repository and `/actions/runs/<run_id>/attempts/<attempt>` in `build.json`. Check that the certificate's repository ID is `1511474322` and the trigger is `push`. These checks establish what the specified GitHub workflow attested. An independent rebuild tests whether the source produces those bytes.

## Independently rebuild and compare

Use a separate clean Linux x86-64 environment with no signing settings, a fresh checkout of the reviewed commit, and the verified downloads above. Match the [build workflow](../.github/workflows/release-build.yml): Temurin 17.0.21.1+2, SDK platform 36 revision 2, Build Tools 35.0.0, platform-tools 37.0.3 and the checked-in Gradle wrapper. Keep the default server configuration. Do not use a signing workstation with local Gradle signing settings for this step.

```bash
export GRADLE_USER_HOME="$(mktemp -d)"
export TZ=UTC
unset TUIVOZ_API_BASE_URL
./gradlew --no-daemon --no-build-cache --no-configuration-cache --dependency-verification=strict :app:assembleRelease
rebuilt=app/build/outputs/apk/release/app-release-unsigned.apk
cmp -- "$rebuilt" "$downloads/unsigned.apk"
```

For an independent signature copy, use the pinned `apksigcopier` 1.1.1 Python wheel in this disposable environment. Its upstream is archived. The project scripts do not depend on it. Check the wheel hash before importing it.

```bash
scratch=$(mktemp -d)
wheel="$scratch/apksigcopier.whl"
curl -fsSL --proto '=https' -o "$wheel" https://files.pythonhosted.org/packages/46/56/8396b514b13012e8cd229fd501c34130155d07a4786c56bdd07ad3ce21f6/apksigcopier-1.1.1-py3-none-any.whl
echo "0834bb7d6f3607bb0994cf8cd2e26b8f0c9d481e13b75872e0fa9cec052e519b  $wheel" | sha256sum --check --strict
signed="$downloads/TuiVoz-$tag.apk"
cp -- "$rebuilt" "$scratch/copied.apk"
python3 -IB - "$wheel" "$signed" "$scratch/copied.apk" <<'PY'
import sys
sys.path.insert(0, sys.argv[1])
import apksigcopier
block = apksigcopier.extract_v2_sig(sys.argv[2])
apksigcopier.patch_v2_sig(block, sys.argv[3])
PY
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs "$scratch/copied.apk"
cmp -- "$scratch/copied.apk" "$signed"
```

Require both comparisons to exit successfully and the verified certificate to match your trusted fingerprint. If they differ, preserve the files and tool versions for investigation. Two builds on the same host have matched locally; cross-machine reproducibility remains unconfirmed.
