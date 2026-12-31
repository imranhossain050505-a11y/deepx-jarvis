#!/usr/bin/env bash
set -euo pipefail

# Helper script to point this repository at your own GitHub repo, push main,
# and push tag v4.9.0 to trigger the automated Release workflow.
#
# Usage:
#   bash scripts/push-fork-release.sh https://github.com/<YOUR_USERNAME>/deepx-jarvis.git [v4.9.0]

FORK_URL="${1:-}"
TAG="${2:-v4.9.0}"

if [ -z "$FORK_URL" ]; then
  echo "Usage: bash scripts/push-fork-release.sh https://github.com/<YOUR_USERNAME>/deepx-jarvis.git [v4.9.0]"
  exit 1
fi

git remote get-url upstream >/dev/null 2>&1 || git remote rename origin upstream
git remote remove origin >/dev/null 2>&1 || true
git remote add origin "$FORK_URL"

echo "Remotes configured:"
git remote -v

if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "Warning: You have uncommitted changes. Review with 'git status' and commit first."
  exit 1
fi

git push -u origin main
git tag -f "$TAG"
git push -f origin "$TAG"
echo "Done! Check GitHub Actions on $FORK_URL -> Actions -> Release DeepX Jarvis BD Edition."
