#!/usr/bin/env bash
# Rebrands the web client at build time, before the phone server is built. The source tree stays
# identical to upstream T3 Code so syncing the fork stays painless, while what this fork ships
# uses its own name and icons, as TRADEMARK.md requires.
set -euo pipefail
cd "$(dirname "$0")/../../.."

NAME="${POCKET_APP_NAME:-Pocket Agents}"

# Visible product name in the web client (string literals and translations only; "T3 Code" with a
# space never appears in identifiers).
grep -rlZ --include='*.ts' --include='*.tsx' --include='*.json' --include='*.html' --include='*.webmanifest' \
  "T3 Code" apps/web/src apps/web/index.html apps/web/vite.config.ts apps/web/public \
  | xargs -0 -r sed -i "s/T3 Code/${NAME}/g"

cp apps/android/branding/web/* apps/web/public/
echo "Rebranded the web client as \"${NAME}\"."
