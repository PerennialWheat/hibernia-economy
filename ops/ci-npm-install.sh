#!/usr/bin/env bash
# Only retry the npm content-cache rename race observed on hosted runners.
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
install_deps() { npm ci --no-audit --no-fund "$@"; }
if install_deps 2>&1 | tee "$tmp/install.log"; then
  exit 0
else
  status=$?
fi
if grep -Eq 'npm (error|ERR!) (ENOENT|EEXIST).*rename.*[/]_cacache/' "$tmp/install.log"; then
  echo 'npm cache rename failed. Retrying once with an empty cache.'
  install_deps --cache "$tmp/cache"
else
  exit "$status"
fi
