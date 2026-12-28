# Check an APK before installing

Download **`TuiVoz-<tag>.apk`** from [Releases](https://github.com/NvnStar/TuiVoz-android/releases). The filename includes the full tag, including its leading `v` and any beta suffix. **Do not install `unsigned.apk`.**

- **Before installing:** [Check the download and signer](#check-the-download-and-signer), then [check the package and version](#check-the-package-and-version).
- **Auditing a release:** [Verify the assets and build provenance](#verify-a-release-and-its-build-provenance), then [rebuild from source](#independently-rebuild-and-compare).
- **Publishing a version:** Follow the [maintainer guide](releasing.md).

## Check the download and signer

You need two SHA-256 values:

| Value | Where to find it | What it identifies |
| --- | --- | --- |
| APK checksum | The signed APK's line in `SHA256SUMS` or the signed APK digest in `release-notes.md` | The exact file for this version |
| Certificate fingerprint | `certificate_sha256` in [release/policy.json](../release/policy.json) at the intended tag | The signing identity shared by compatible updates |

Confirm the fingerprint through an independent trusted source, such as a previously verified release using the same signing key.

On Linux with Android SDK Build Tools 35.0.0 installed, run these commands in Bash. Enter the path to the signed APK when prompted.

```bash
read -r -p 'Signed APK path: ' apk
sha256sum -- "$apk"
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs "$apk"
```

1. Compare the `sha256sum` output with the **APK checksum** for that version.
2. Require `apksigner` to exit successfully, both v2 and v3 to verify, and exactly one signer.
3. Compare **Signer #1 certificate SHA-256 digest** with the trusted certificate fingerprint. Stop if either value is unavailable or any check fails.

## Check the package and version

With [Android SDK Command-Line Tools](https://developer.android.com/tools/apkanalyzer) on your `PATH`, run:

```sh
apkanalyzer manifest application-id "$apk"
apkanalyzer manifest version-name "$apk"
apkanalyzer manifest version-code "$apk"
apkanalyzer manifest debuggable "$apk"
```

Expect `vn.tuivoz.app`, the advertised version name and code, and `false` for debuggable. If Android rejects an update, keep the installed app and investigate before uninstalling. Uninstalling removes local drafts.

## Release files explained

| Files | Purpose |
| --- | --- |
| `TuiVoz-<tag>.apk` | The only installable download |
| `SHA256SUMS`, `release-notes.md` | File checksums and a permanent copy of the release notes |
| `unsigned.apk`, `build.json`, `provenance.json` | The original CI build, its build record and the signed attestation covering both |
| `verification.json` | The verification run, signed APK checksum and signing certificate fingerprint |
| `LICENSE`, `THIRD_PARTY_NOTICES.md`, `Apache-2.0.txt`, `catppuccin.txt`, `protobuf.txt` | Terms and attribution for the app and its dependencies |
| Source code (ZIP or tar.gz) | GitHub's automatic source archives. Use a Git checkout for the rebuild below. |

## Verify a release and its build provenance

Use a trusted checkout of the public repository at the intended tag. Review the tag's commit and the fingerprint in [release/policy.json](../release/policy.json) against independent trusted information. The commands below use the exact tag at `HEAD`.

### Download and audit the assets

Use the [release tools and a trusted GitHub CLI](releasing.md#local-signing-environment). Only GitHub read access is needed for this audit. Run from the repository root in Bash and keep the same shell for the following steps. Stop on any failure.

```bash
set -euo pipefail
tag=$(git describe --tags --exact-match --match 'v[0-9]*' HEAD)
commit=$(git rev-parse "refs/tags/$tag^{commit}")
test "$(git rev-parse HEAD)" = "$commit"
repo=NvnStar/TuiVoz-android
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

The audit checks the asset checksums, workflow, tag, commit, GitHub-hosted build attempt and the attestation for `unsigned.apk` and `build.json`. It checks the manifest, copies the public signature onto the unsigned bytes, requires an exact match with `TuiVoz-<tag>.apk` and verifies the signer for current and older Android devices. The published bundle remains usable after temporary Actions artifacts expire.

### Inspect the build attestation separately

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

### Compare the unsigned build

Use a clean Linux x86-64 environment without signing settings. Start with a fresh Git checkout at the reviewed tag and the verified downloads above. The APK embeds the Git revision in `META-INF/version-control-info.textproto`, so an earlier checkout can produce a different checksum even when the app code is identical.

Match the JDK and Android SDK revisions in the [build workflow](../.github/workflows/release-build.yml) at that tag. Use the checked-in Gradle wrapper and default server configuration.

```bash
export GRADLE_USER_HOME="$(mktemp -d)"
export TZ=UTC
unset TUIVOZ_API_BASE_URL
./gradlew --no-daemon --no-build-cache --no-configuration-cache --dependency-verification=strict :app:assembleRelease
rebuilt=app/build/outputs/apk/release/app-release-unsigned.apk
cmp -- "$rebuilt" "$downloads/unsigned.apk"
```

### Reconstruct the signed APK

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

Require both `cmp` commands to exit successfully and the verified certificate to match your trusted fingerprint. If they differ, preserve the files and tool versions for investigation.
