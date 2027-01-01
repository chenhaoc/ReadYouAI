#!/usr/bin/env bash

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SOURCE_SCRIPT="${REPO_ROOT}/scripts/build-github-debug.sh"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "${TMP_DIR}"' EXIT

PROJECT_DIR="${TMP_DIR}/project"
mkdir -p "${PROJECT_DIR}/scripts" "${PROJECT_DIR}/app/build/outputs/apk/githubAi/debug"
cp "${SOURCE_SCRIPT}" "${PROJECT_DIR}/scripts/build-github-debug.sh"
chmod +x "${PROJECT_DIR}/scripts/build-github-debug.sh"
git -C "${TMP_DIR}" init -q "${PROJECT_DIR}"

mkdir -p "${PROJECT_DIR}/bin"
FAKE_SYSCTL="${PROJECT_DIR}/bin/sysctl"
cat > "${PROJECT_DIR}/bin/scutil" <<'EOF'
#!/usr/bin/env bash
if [[ "${1:-}" == "--get" && "${2:-}" == "ComputerName" ]]; then
  printf 'test-host\n'
  exit 0
fi
exit 1
EOF
chmod +x "${PROJECT_DIR}/bin/scutil"
cat > "${PROJECT_DIR}/bin/nproc" <<'EOF'
#!/usr/bin/env bash
printf '8\n'
EOF
chmod +x "${PROJECT_DIR}/bin/nproc"
cat > "${FAKE_SYSCTL}" <<'EOF'
#!/usr/bin/env bash
if [[ "${1:-}" == "-n" && "${2:-}" == "hw.logicalcpu" ]]; then
  echo 8
  exit 0
fi
echo "Unexpected sysctl args: $*" >&2
exit 1
EOF
chmod +x "${FAKE_SYSCTL}"

FAKE_JAVA_HOME="${PROJECT_DIR}/fake-java-home"
mkdir -p "${FAKE_JAVA_HOME}/bin"
cat > "${FAKE_JAVA_HOME}/bin/java" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF
chmod +x "${FAKE_JAVA_HOME}/bin/java"

FAKE_ANDROID_SDK="${PROJECT_DIR}/fake-android-sdk"
mkdir -p "${FAKE_ANDROID_SDK}/platform-tools"
cat > "${FAKE_ANDROID_SDK}/platform-tools/adb" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF
chmod +x "${FAKE_ANDROID_SDK}/platform-tools/adb"


cat > "${PROJECT_DIR}/gradlew" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$@" > gradle-args.log

TASK=""
for arg in "$@"; do
  case "$arg" in
    assembleGithubAiDebug|assembleGithubAiRelease|assembleGithubAiReleaseFast)
      TASK="$arg"
      ;;
  esac
done

if [[ "$TASK" == "assembleGithubAiRelease" ]]; then
  mkdir -p app/build/outputs/apk/githubAi/release
  : > app/build/outputs/apk/githubAi/release/fake-release.apk
elif [[ "$TASK" == "assembleGithubAiReleaseFast" ]]; then
  mkdir -p app/build/outputs/apk/githubAi/releaseFast
  : > app/build/outputs/apk/githubAi/releaseFast/fake-release-fast.apk
else
  mkdir -p app/build/outputs/apk/githubAi/debug
  : > app/build/outputs/apk/githubAi/debug/fake-debug.apk
fi
EOF
chmod +x "${PROJECT_DIR}/gradlew"

assert_contains() {
  local haystack="$1"
  local needle="$2"
  if [[ "${haystack}" != *"${needle}"* ]]; then
    echo "Expected to find: ${needle}" >&2
    echo "Actual: ${haystack}" >&2
    exit 1
  fi
}

assert_not_contains() {
  local haystack="$1"
  local needle="$2"
  if [[ "${haystack}" == *"${needle}"* ]]; then
    echo "Did not expect to find: ${needle}" >&2
    echo "Actual: ${haystack}" >&2
    exit 1
  fi
}

LOG_DIR="${PROJECT_DIR}/logs"
mkdir -p "${LOG_DIR}"

run_case() {
  local name="$1"
  shift

  (
    cd "${PROJECT_DIR}"
    export PATH="${FAKE_JAVA_HOME}/bin:${PROJECT_DIR}/bin:${FAKE_ANDROID_SDK}/platform-tools:${PATH}"
    export JAVA_HOME="${FAKE_JAVA_HOME}"
    export ANDROID_SDK_ROOT="${FAKE_ANDROID_SDK}"
    export ANDROID_HOME="${ANDROID_SDK_ROOT}"
    export READYOU_BUILD_LOCAL=1
    rm -f gradle-args.log
    ./scripts/build-github-debug.sh "$@" >"${LOG_DIR}/${name}.log" 2>&1
  )
}

run_case default
DEFAULT_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${DEFAULT_ARGS}" "assembleGithubAiDebug"
assert_contains "${DEFAULT_ARGS}" "--daemon"
assert_contains "${DEFAULT_ARGS}" "--build-cache"
assert_contains "${DEFAULT_ARGS}" "--max-workers=8"
assert_not_contains "${DEFAULT_ARGS}" "--parallel"

run_case debug_alias debug
DEBUG_ALIAS_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${DEBUG_ALIAS_ARGS}" "assembleGithubAiDebug"
assert_contains "${DEBUG_ALIAS_ARGS}" "--daemon"
assert_contains "${DEBUG_ALIAS_ARGS}" "--build-cache"
assert_not_contains "${DEBUG_ALIAS_ARGS}" "--parallel"

(
  cd "${PROJECT_DIR}"
  if ./scripts/build-github-debug.sh fast-debug >"${LOG_DIR}/fast_debug_error.log" 2>&1; then
    echo "Expected fast-debug alias invocation to fail." >&2
    exit 1
  fi
)
FAST_DEBUG_ERROR_LOG="$(cat "${LOG_DIR}/fast_debug_error.log")"
assert_contains "${FAST_DEBUG_ERROR_LOG}" "fast-debug alias is removed"

run_case release_alias release
RELEASE_ALIAS_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${RELEASE_ALIAS_ARGS}" "assembleGithubAiRelease"
assert_contains "${RELEASE_ALIAS_ARGS}" "--daemon"
assert_contains "${RELEASE_ALIAS_ARGS}" "--max-workers=8"
assert_contains "${RELEASE_ALIAS_ARGS}" "-x lintVitalAnalyzeGithubAiRelease -x lintVitalGithubAiRelease"
assert_contains "${RELEASE_ALIAS_ARGS}" "-Dorg.gradle.jvmargs=-Xmx8192M"
assert_contains "${DEBUG_ALIAS_ARGS}" "-Dorg.gradle.jvmargs=-Xmx8192M"

run_case release_fast_alias releaseFast
RELEASE_FAST_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${RELEASE_FAST_ARGS}" "assembleGithubAiReleaseFast"
assert_contains "${RELEASE_FAST_ARGS}" "-x lintVitalAnalyzeGithubAiReleaseFast -x lintVitalGithubAiReleaseFast"
assert_contains "${RELEASE_FAST_ARGS}" "-Dorg.gradle.jvmargs=-Xmx8192M"

run_case release_fast_kebab release-fast
RELEASE_FAST_KEBAB_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${RELEASE_FAST_KEBAB_ARGS}" "assembleGithubAiReleaseFast"

(
  cd "${PROJECT_DIR}"
  export PATH="${FAKE_JAVA_HOME}/bin:${PROJECT_DIR}/bin:${FAKE_ANDROID_SDK}/platform-tools:${PATH}"
  export JAVA_HOME="${FAKE_JAVA_HOME}"
  export ANDROID_SDK_ROOT="${FAKE_ANDROID_SDK}"
  export ANDROID_HOME="${ANDROID_SDK_ROOT}"
  export READYOU_BUILD_LOCAL=1
  export READYOU_RELEASE_LINT=1
  rm -f gradle-args.log
  ./scripts/build-github-debug.sh release >"${LOG_DIR}/release_with_lint.log" 2>&1
)
RELEASE_LINT_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${RELEASE_LINT_ARGS}" "assembleGithubAiRelease"
assert_not_contains "${RELEASE_LINT_ARGS}" "lintVitalAnalyzeGithubAiRelease"

(
  cd "${PROJECT_DIR}"
  if ./scripts/build-github-debug.sh release --profile 1core >"${LOG_DIR}/profile_error.log" 2>&1; then
    echo "Expected --profile invocation to fail." >&2
    exit 1
  fi
)
PROFILE_ERROR_LOG="$(cat "${LOG_DIR}/profile_error.log")"
assert_contains "${PROFILE_ERROR_LOG}" "Resource profiles are removed"

run_case explicit_task compileGithubAiDebugKotlin
EXPLICIT_TASK_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${EXPLICIT_TASK_ARGS}" "compileGithubAiDebugKotlin"
assert_contains "${EXPLICIT_TASK_ARGS}" "--max-workers=8"

CURRENT_HOST="test-host"
LOCK_DIR="${PROJECT_DIR}/.git/readyou-android-build.lock"
mkdir -p "${LOCK_DIR}"
printf '%s\n' "${CURRENT_HOST}" > "${LOCK_DIR}/host"
printf '%s\n' "assembleGithubAiDebug" > "${LOCK_DIR}/task"
printf '%s\n' "/tmp/lock-holder" > "${LOCK_DIR}/cwd"
printf '%s\n' "2026-04-18 00:00:00 +0800" > "${LOCK_DIR}/started_at"
(
  sleep 2
  rm -rf "${LOCK_DIR}"
) &
LOCK_HOLDER_PID=$!
printf '%s\n' "${LOCK_HOLDER_PID}" > "${LOCK_DIR}/pid"
run_case waiting_for_lock
wait "${LOCK_HOLDER_PID}"
WAITING_LOG="$(cat "${LOG_DIR}/waiting_for_lock.log")"
assert_contains "${WAITING_LOG}" "Another repository build is already running. Waiting for it to finish"
assert_contains "${WAITING_LOG}" "Active task: assembleGithubAiDebug"

cat > "${PROJECT_DIR}/bin/ssh" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "${SSH_LOG}"
if [[ "$*" == *"test -d "* ]]; then
  exit 0
fi
exit 0
EOF
chmod +x "${PROJECT_DIR}/bin/ssh"

cat > "${PROJECT_DIR}/bin/rsync" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "${RSYNC_LOG}"
exit 0
EOF
chmod +x "${PROJECT_DIR}/bin/rsync"

(
  cd "${PROJECT_DIR}"
  export PATH="${PROJECT_DIR}/bin:${FAKE_JAVA_HOME}/bin:${FAKE_ANDROID_SDK}/platform-tools:${PATH}"
  export SSH_LOG="${LOG_DIR}/remote_ssh.log"
  export RSYNC_LOG="${LOG_DIR}/remote_rsync.log"
  export READYOU_BUILD_LOCAL=0
  export READYOU_REMOTE_BUILD_HOST="fake-pro"
  export READYOU_REMOTE_BUILD_DIR=".cache/readyou-remote-build/ReadYou"
  export READYOU_BUILD_CONFIG="${TMP_DIR}/missing.env"
  rm -f "${SSH_LOG}" "${RSYNC_LOG}"
  ./scripts/build-github-debug.sh :app:testGithubAiDebugUnitTest >"${LOG_DIR}/remote.log" 2>&1
)
REMOTE_SSH_LOG="$(cat "${LOG_DIR}/remote_ssh.log")"
REMOTE_RSYNC_LOG="$(cat "${LOG_DIR}/remote_rsync.log")"
assert_contains "${REMOTE_SSH_LOG}" "fake-pro"
assert_contains "${REMOTE_SSH_LOG}" "READYOU_BUILD_LOCAL=1"
assert_contains "${REMOTE_SSH_LOG}" "./scripts/build-github-debug.sh :app:testGithubAiDebugUnitTest"
assert_contains "${REMOTE_RSYNC_LOG}" "fake-pro:.cache/readyou-remote-build/ReadYou/"
assert_not_contains "${REMOTE_RSYNC_LOG}" "app/build/outputs/apk/"
assert_not_contains "${REMOTE_RSYNC_LOG}" "--update"
assert_not_contains "$(cat "${LOG_DIR}/remote.log")" "APK:"

# Verify build.env is loaded in --local mode (e.g. READYOU_BUILD_MAX_WORKERS)
CUSTOM_ENV="${TMP_DIR}/custom.env"
cat > "${CUSTOM_ENV}" <<'EOF'
READYOU_BUILD_MAX_WORKERS=3
EOF
(
  cd "${PROJECT_DIR}"
  export PATH="${FAKE_JAVA_HOME}/bin:${PROJECT_DIR}/bin:${FAKE_ANDROID_SDK}/platform-tools:${PATH}"
  export JAVA_HOME="${FAKE_JAVA_HOME}"
  export ANDROID_SDK_ROOT="${FAKE_ANDROID_SDK}"
  export ANDROID_HOME="${ANDROID_SDK_ROOT}"
  export READYOU_BUILD_CONFIG="${CUSTOM_ENV}"
  rm -f gradle-args.log
  ./scripts/build-github-debug.sh --local compileGithubAiDebugKotlin >"${LOG_DIR}/local_env.log" 2>&1
)
LOCAL_ENV_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${LOCAL_ENV_ARGS}" "--max-workers=3"

# Verify failed remote unit test propagates exit code and still syncs test-results
cat > "${PROJECT_DIR}/bin/ssh" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "${SSH_LOG}"
if [[ "$*" == *"./scripts/build-github-debug.sh"* ]]; then
  exit 42
fi
if [[ "$*" == *"test -d "* ]]; then
  exit 0
fi
exit 0
EOF
chmod +x "${PROJECT_DIR}/bin/ssh"
REMOTE_FAIL_EXIT=0
(
  cd "${PROJECT_DIR}"
  export PATH="${PROJECT_DIR}/bin:${FAKE_JAVA_HOME}/bin:${FAKE_ANDROID_SDK}/platform-tools:${PATH}"
  export SSH_LOG="${LOG_DIR}/remote_fail_ssh.log"
  export RSYNC_LOG="${LOG_DIR}/remote_fail_rsync.log"
  export READYOU_BUILD_LOCAL=0
  export READYOU_REMOTE_BUILD_HOST="fake-pro"
  export READYOU_REMOTE_BUILD_DIR="~/.cache/readyou-remote-build/ReadYou"
  export READYOU_BUILD_CONFIG="${TMP_DIR}/missing.env"
  rm -f "${SSH_LOG}" "${RSYNC_LOG}"
  ./scripts/build-github-debug.sh :app:testGithubAiDebugUnitTest >"${LOG_DIR}/remote_fail.log" 2>&1
) || REMOTE_FAIL_EXIT=$?
if [[ "${REMOTE_FAIL_EXIT}" -ne 42 ]]; then
  echo "Expected remote failure exit code 42, got ${REMOTE_FAIL_EXIT}" >&2
  exit 1
fi
REMOTE_FAIL_RSYNC_LOG="$(cat "${LOG_DIR}/remote_fail_rsync.log")"
assert_contains "${REMOTE_FAIL_RSYNC_LOG}" "app/build/test-results/"
assert_not_contains "${REMOTE_FAIL_RSYNC_LOG}" "app/build/outputs/apk/"
assert_not_contains "${REMOTE_FAIL_RSYNC_LOG}" "~/"

# Verify linked git worktree (.git as a regular file) does not hang lock acquisition and excludes .git
WORKTREE_DIR="${TMP_DIR}/linked-worktree"
mkdir -p "${WORKTREE_DIR}/scripts"
cp "${SOURCE_SCRIPT}" "${WORKTREE_DIR}/scripts/build-github-debug.sh"
chmod +x "${WORKTREE_DIR}/scripts/build-github-debug.sh"
printf 'gitdir: /nonexistent/repo/.git/worktrees/linked\n' > "${WORKTREE_DIR}/.git"
cat > "${PROJECT_DIR}/bin/ssh" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "${SSH_LOG}"
exit 0
EOF
chmod +x "${PROJECT_DIR}/bin/ssh"
(
  cd "${WORKTREE_DIR}"
  export PATH="${PROJECT_DIR}/bin:${FAKE_JAVA_HOME}/bin:${FAKE_ANDROID_SDK}/platform-tools:${PATH}"
  export SSH_LOG="${LOG_DIR}/worktree_ssh.log"
  export RSYNC_LOG="${LOG_DIR}/worktree_rsync.log"
  export READYOU_BUILD_LOCAL=0
  export READYOU_REMOTE_BUILD_HOST="fake-pro"
  export READYOU_REMOTE_BUILD_DIR=".cache/readyou-remote-build/ReadYou"
  export READYOU_BUILD_CONFIG="${TMP_DIR}/missing.env"
  rm -f "${SSH_LOG}" "${RSYNC_LOG}"
  ./scripts/build-github-debug.sh :app:testGithubAiDebugUnitTest >"${LOG_DIR}/worktree.log" 2>&1
)
WORKTREE_RSYNC_LOG="$(cat "${LOG_DIR}/worktree_rsync.log")"
assert_contains "${WORKTREE_RSYNC_LOG}" "--exclude=.git"

(
  cd "${PROJECT_DIR}"
  export PATH="${PROJECT_DIR}/bin:${FAKE_JAVA_HOME}/bin:${FAKE_ANDROID_SDK}/platform-tools:${PATH}"
  export JAVA_HOME="${FAKE_JAVA_HOME}"
  export ANDROID_SDK_ROOT="${FAKE_ANDROID_SDK}"
  export ANDROID_HOME="${ANDROID_SDK_ROOT}"
  export SSH_LOG="${LOG_DIR}/local_override_ssh.log"
  export RSYNC_LOG="${LOG_DIR}/local_override_rsync.log"
  export READYOU_BUILD_LOCAL=0
  export READYOU_REMOTE_BUILD_HOST="fake-pro"
  export READYOU_BUILD_CONFIG="${TMP_DIR}/missing.env"
  rm -f gradle-args.log "${SSH_LOG}" "${RSYNC_LOG}"
  ./scripts/build-github-debug.sh --local compileGithubAiDebugKotlin >"${LOG_DIR}/local_override.log" 2>&1
)
if [[ -f "${LOG_DIR}/local_override_ssh.log" ]]; then
  echo "Did not expect --local to invoke ssh." >&2
  exit 1
fi
LOCAL_OVERRIDE_ARGS="$(tr '\n' ' ' < "${PROJECT_DIR}/gradle-args.log")"
assert_contains "${LOCAL_OVERRIDE_ARGS}" "compileGithubAiDebugKotlin"

echo "build-github-debug.sh tests passed"
