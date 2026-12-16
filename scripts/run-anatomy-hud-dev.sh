#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

export WEASIS_USER_HOME="${WEASIS_ANATOMY_HUD_HOME:-$HOME/.weasis-anatomy-hud-dev}"
export WEASIS_GOSH_PORT="${WEASIS_ANATOMY_HUD_GOSH_PORT:-17181}"
export WEASIS_PROFILE="${WEASIS_ANATOMY_HUD_PROFILE:-anatomy-hud}"
export WEASIS_NAME="${WEASIS_ANATOMY_HUD_NAME:-Weasis Anatomy HUD (Dev)}"
export WEASIS_MAVEN_REPO="${WEASIS_ANATOMY_HUD_MAVEN_REPO:-$HOME/.m2/weasis-anatomy-hud-repo}"
export WEASIS_LUMBAR_AI_ROOT="${WEASIS_LUMBAR_AI_ROOT:-$HOME/.weasis/ai/lumbar}"

# JDK 26 fixes JDK-8372757, a native macOS accessibility crash in Swing popup menus.
REPORT_COMPOSER_JAVA_HOME="${WEASIS_REPORT_COMPOSER_JAVA_HOME:-/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home}"
if [[ ! -x "$REPORT_COMPOSER_JAVA_HOME/bin/java" ]]; then
  echo "Weasis Anatomy HUD requires the Homebrew OpenJDK 26 runtime."
  echo "Install it with: brew install openjdk"
  exit 1
fi
export JAVA_HOME="$REPORT_COMPOSER_JAVA_HOME"

exec "$ROOT/scripts/run-weasis-dev.sh" "$@"
