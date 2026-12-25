#!/usr/bin/env bash
set -euo pipefail
cd -- "${RUNNER_TEMP:?}"
mkdir release-cli
cd release-cli
curl --fail --silent --show-error --location --proto '=https' --retry 3 \
  -o gh.tar.gz https://github.com/cli/cli/releases/download/v2.108.0/gh_2.108.0_linux_amd64.tar.gz
echo '09e70fd99387e52be0194131aafbac111d3404970ccc0a936f77654bba5f691e  gh.tar.gz' | sha256sum --check --strict
tar -xzf gh.tar.gz --strip-components=2 gh_2.108.0_linux_amd64/bin/gh
echo "$PWD" >> "${GITHUB_PATH:?}"
