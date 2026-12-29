#!/usr/bin/env bash
# Run from economy-explorer. Knip's findings are advisory. Setup and analysis errors still fail CI.
set -euo pipefail
base=$(git merge-base HEAD origin/main)
ops=$(cd ../ops && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

scan() {
  npx --yes "$1" --no-exit-code --reporter symbols --reporter json --output-file "json=$2"
}

scan "$1" "$tmp/current.json"
if git diff --quiet "$base" HEAD -- .; then
  cp "$tmp/current.json" "$tmp/base.json"
else
  mkdir "$tmp/explorer"
  git -C .. archive "$base:economy-explorer" | tar -xf - -C "$tmp/explorer"
  (
    cd "$tmp/explorer"
    npm_config_ignore_scripts=true npm_config_prefer_offline=true bash "$ops/ci-npm-install.sh"
    scan "$1" "$tmp/base.json"
  )
fi
node "$ops/../.github/scripts/knip-report.mjs" "$base" "$tmp/base.json" "$tmp/current.json" | tee -a "$GITHUB_STEP_SUMMARY"
