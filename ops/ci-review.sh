#!/usr/bin/env bash
# Run from the economy checkout. Only compare revisions; never execute incoming main.
set -euo pipefail
if ! git rev-parse --quiet --verify "${BASE:-0}^{commit}" >/dev/null; then
  BASE=$(git rev-parse HEAD^1)
fi
node economy-flyway/scripts/check-migrations.mjs "$BASE"
mkdir -p build/reports
python3 -B ops/port-check.py --ci-review >build/reports/divergences.txt
{
  echo '### Economy overrides since the recorded review'
  sed -n '/^[^ ]/s/^/    /p' build/reports/divergences.txt
  echo 'See divergences.txt for paths. An unchanged override warrants review even after a conflict-free merge.'
  echo '### Pending changes from origin/main'
  python3 -B ops/review-upstream.py . origin/main --summary | sed 's/^/    /'
  # A push can include several upstream merges as well as ordinary port commits.
  for merge in $(git rev-list --first-parent --merges "$BASE..HEAD"); do
    if git merge-base --is-ancestor "$merge^2" origin/main; then
      echo "### Upstream merge $merge"
      python3 -B ops/review-upstream.py . --merge "$merge" --summary | sed 's/^/    /'
    fi
  done
} >>"$GITHUB_STEP_SUMMARY"

spec=treasury-rest-api/openapi/openapi.json
if ! git diff --quiet "$BASE" HEAD -- "$spec"; then
  mkdir -p build/oasdiff
  git show "$BASE:$spec" >build/oasdiff/base.json
  echo 'contract=true' >>"$GITHUB_OUTPUT"
fi

# Rehearse the most recent actual schema transition when HEAD is docs/code only.
if git diff --quiet "$BASE" HEAD -- economy-flyway/src/main/resources/db/migration; then
  last=$(git log -1 --first-parent --format=%H -- economy-flyway/src/main/resources/db/migration)
  BASE=$(git rev-parse "$last^1")
fi
echo "upgrade=$BASE" >>"$GITHUB_OUTPUT"
