#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 || ! -f "$1" ]]; then
    echo "Usage: bash sample-app/debug-sample.sh /path/to/android/lldb-server" >&2
    exit 2
fi

adb=("${ADB:-adb}")
app=com.github.shehans.rustandroid.sample
device_port="${RUST_ANDROID_DEBUG_PORT:-5039}"
if [[ ! "$device_port" =~ ^[0-9]{1,5}$ ]] || (( 10#$device_port < 1 || 10#$device_port > 65535 )); then
    echo "RUST_ANDROID_DEBUG_PORT must be a TCP port from 1 to 65535." >&2
    exit 2
fi

serial="$("${adb[@]}" get-serialno)"
adb+=(-s "$serial")
pid="$("${adb[@]}" shell pidof "$app")"
if [[ ! "$pid" =~ ^[0-9]+$ ]]; then
    echo "Launch the sample app from RustRover and end any prior debug session first." >&2
    exit 1
fi

"${adb[@]}" shell -T "run-as $app sh -c 'set -e; mkdir -p files/rust-android; tmp=\$(mktemp files/rust-android/.lldb.XXXXXX); trap \"rm -f \\\"\$tmp\\\"\" EXIT; cat > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" files/rust-android/lldb-server'" < "$1"
host_port="$("${adb[@]}" forward tcp:0 "tcp:$device_port")"
pid_file="files/rust-android/.lldb-server-$host_port.pid"
cleanup() {
    "${adb[@]}" shell "run-as $app sh -c 'if [ -f $pid_file ]; then kill -TERM \$(cat $pid_file) 2>/dev/null; rm -f $pid_file; fi'" >/dev/null 2>&1 || true
    "${adb[@]}" forward --remove "tcp:$host_port" >/dev/null 2>&1 || true
}
trap cleanup EXIT
trap 'exit 130' INT TERM

echo "RustRover LLDB connection URL: connect://127.0.0.1:$host_port"
slide="$("${adb[@]}" shell "run-as $app cat /proc/$pid/maps" | awk '
    $3 == "00000000" && $NF ~ /\/librust_android_example\.so$/ {
        split($1, range, "-")
        print "0x" range[1]
        exit
    }
' || true)"
if [[ -n "$slide" ]]; then
    echo "If LLDB has not mapped the sample library, run this in its debugger console:"
    echo "target modules load --file librust_android_example.so --slide $slide"
fi
"${adb[@]}" shell "run-as $app sh -c 'echo \$\$ > $pid_file; exec files/rust-android/lldb-server gdbserver 127.0.0.1:$device_port --attach $pid'"
