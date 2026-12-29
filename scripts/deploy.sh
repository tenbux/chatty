#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
APP_NAME="Chatty"
INSTALL_PATH="$HOME/Applications/${APP_NAME}.app"
INSTALLED_JAR="${INSTALL_PATH}/Contents/app/${APP_NAME}.jar"
STOP_TIMEOUT=20
START_TIMEOUT=20

is_running() {
    pgrep -x "$APP_NAME" > /dev/null
}

# lsof matches the file itself, not just its path, so a process that still has
# the replaced jar open is not listed.
is_running_installed_build() {
    local pid
    pid=$(pgrep -x "$APP_NAME") || return 1
    lsof -t -- "$INSTALLED_JAR" | grep -qx "$pid"
}

# Build before stopping the app: if it is opened again while the build runs, the
# old version stays open and the final "open" only brings that to the front.
echo "==> Building..."
cd "$PROJECT_DIR"
if ! BUILD_OUTPUT=$(./gradlew macBuild 2>&1); then
    echo "$BUILD_OUTPUT"
    echo "BUILD FAILED: aborting deploy, ${APP_NAME} was not touched."
    exit 1
fi
echo "$BUILD_OUTPUT" | grep "BUILD"

echo "==> Stopping ${APP_NAME}..."
pkill -x "$APP_NAME" || true
for ((i = 0; i < STOP_TIMEOUT; i++)); do
    is_running || break
    sleep 1
done
if is_running; then
    echo "ERROR: ${APP_NAME} did not quit within ${STOP_TIMEOUT}s. Nothing was installed."
    exit 1
fi

echo "==> Installing to ${INSTALL_PATH}..."
rm -rf "$INSTALL_PATH"
cp -R "${PROJECT_DIR}/build/jpackage-mac/${APP_NAME}.app" "$INSTALL_PATH"

BINARY_TIME=$(stat -f "%Sm" -t "%Y-%m-%d %H:%M:%S" "${INSTALL_PATH}/Contents/MacOS/${APP_NAME}")
echo "    Binary timestamp: ${BINARY_TIME}"

echo "==> Launching..."
open "$INSTALL_PATH"
for ((i = 0; i < START_TIMEOUT; i++)); do
    if is_running_installed_build; then
        echo "==> Running the new build (pid $(pgrep -x "$APP_NAME")). Deploy complete."
        exit 0
    fi
    sleep 1
done

if is_running; then
    echo "ERROR: ${APP_NAME} is running, but not the build that was just installed. Quit and reopen it."
else
    echo "ERROR: ${APP_NAME} is not running after launch."
fi
exit 1
