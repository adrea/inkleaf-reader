#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=env.sh
source "$PROJECT_DIR/env.sh"

cd "$PROJECT_DIR"
exec ./gradlew "$@"
