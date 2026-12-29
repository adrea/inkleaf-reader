#!/usr/bin/env bash
# Source this file to activate the isolated Android build environment for InkLeaf Reader
# in the current shell without modifying global JDK or system paths.

_INKLEAF_PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [ ! -f "$HOME/.sdkman/bin/sdkman-init.sh" ]; then
    echo "Error: SDKMAN not found at $HOME/.sdkman/bin/sdkman-init.sh" >&2
    return 1 2>/dev/null || exit 1
fi

# Load SDKMAN in the current shell (temporarily allow unbound vars required by sdkman-init.sh)
_inkleaf_had_nounset=0
case "$-" in
    *u*) _inkleaf_had_nounset=1; set +u ;;
esac

source "$HOME/.sdkman/bin/sdkman-init.sh"

# Pin project-specific JDK 17 and Gradle 8.9 (does not change global defaults)
sdk use java 17.0.21.1+2-tem >/dev/null
sdk use gradle 8.9 >/dev/null

if [ "$_inkleaf_had_nounset" -eq 1 ]; then
    set -u
fi
unset _inkleaf_had_nounset

export ANDROID_HOME="$_INKLEAF_PROJECT_DIR/.local-env/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export GRADLE_USER_HOME="$_INKLEAF_PROJECT_DIR/.local-env/gradle-home"

for _tool_dir in "$ANDROID_HOME/cmdline-tools/latest/bin" "$ANDROID_HOME/platform-tools"; do
    case ":$PATH:" in
        *":$_tool_dir:"*) ;;
        *) export PATH="$_tool_dir:$PATH" ;;
    esac
done

unset _tool_dir _INKLEAF_PROJECT_DIR
