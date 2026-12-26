#!/bin/sh
# Tests the launcher with stand-ins for the unpacked runner: sh cli/src/launcher/test.sh
launcher=$(cd "$(dirname "$0")" && pwd)/xspec-runner
tmp=$(mktemp -d) || exit 1
trap 'rm -rf "$tmp"' EXIT
unset XSPEC_RUNNER_HOME XDG_DATA_HOME
HOME="$tmp/home dir"
export HOME
hand=$HOME/.local/share/xspec-runner
zed=$HOME/.local/share/zed/extensions/work/xspec
mac="$HOME/Library/Application Support/Zed/extensions/work/xspec"
failed=0

# A runner in folder $1 that prints its name and its arguments, not executable.
fake() {
  mkdir -p "$1/bin" "$1/lib"
  echo "echo '${1##*/}' \"\$#\" \"\$@\"" > "$1/bin/xspec-runner"
}
# check NAME EXIT-CODE TEXT ARGS...: runs the launcher, expecting the code, and TEXT in the output.
check() {
  name=$1 code=$2 text=$3; shift 3
  out=$("$launcher" "$@" 2>&1); got=$?
  case $out in *"$text"*) found=1 ;; *) found=0 ;; esac
  if [ "$got" -eq "$code" ] && [ "$found" -eq 1 ]; then echo "ok: $name"
  else echo "FAILED: $name: exit $got (expected $code), output: $out"; failed=1; fi
}

check "nothing installed" 2 "is not installed"
fake "$hand/xspec-runner-0.9.0"
check "unpacked by hand, arguments kept" 0 "xspec-runner-0.9.0 2 a b c" "a b" c
fake "$zed/xspec-runner-0.10.0/xspec-runner-0.10.0"
check "0.10.0 is newer than 0.9.0" 0 "xspec-runner-0.10.0 0"
fake "$mac/xspec-runner-0.10.2/xspec-runner-0.10.2"
check "macOS folder with a space" 0 "xspec-runner-0.10.2 0"
fake "$zed/unpacking-xspec-runner-0.11.0/xspec-runner-0.11.0"
check "a download still being unpacked is not used" 0 "xspec-runner-0.10.2 0"
mkdir -p "$hand/xspec-runner-1.0.0/bin" "$hand/xspec-runner-1.0.0/lib"
cp "$launcher" "$hand/xspec-runner-1.0.0/bin/xspec-runner"
check "a copy of the launcher is not started" 0 "xspec-runner-0.10.2 0"
fake "$tmp/mine"
XSPEC_RUNNER_HOME=$tmp/mine; export XSPEC_RUNNER_HOME
check "XSPEC_RUNNER_HOME wins" 0 "mine 0"
XSPEC_RUNNER_HOME=$tmp/nowhere
check "a wrong XSPEC_RUNNER_HOME" 2 "has no bin/xspec-runner"
exit $failed
