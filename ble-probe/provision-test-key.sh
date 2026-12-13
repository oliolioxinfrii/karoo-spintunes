#!/usr/bin/env bash
# Development only: provision one fresh key per test, without printing it.
set -euo pipefail
set +x
case "${1-}" in
  ""|--wrong-key) ;;
  *) echo "Usage: bash ble-probe/provision-test-key.sh [--wrong-key]" >&2; exit 2 ;;
esac
ADB=adb.exe
PHONE=$("$ADB" devices -l | awk '/model:Pixel_10a/ && $2=="device" && !found {print $1; found=1}')
[[ -n "$PHONE" ]] || { echo "No connected Pixel 10a found" >&2; exit 1; }
KAROO_PKG=io.karoomedia.bleprobe
PHONE_PKG=io.karoomedia.phoneprobe
"$ADB" -d shell run-as "$KAROO_PKG" id >/dev/null
"$ADB" -s "$PHONE" shell run-as "$PHONE_PKG" id >/dev/null
cleanup() {
    "$ADB" -d shell run-as "$KAROO_PKG" rm -f files/probe-key.txt >/dev/null 2>&1 || true
    "$ADB" -s "$PHONE" shell run-as "$PHONE_PKG" rm -f files/probe-key.txt >/dev/null 2>&1 || true
}
trap cleanup EXIT
key=$(python3 -c 'import secrets; print(secrets.token_hex(16))')
phone_key="$key"
if [[ "${1-}" == --wrong-key ]]; then
    phone_key=$(python3 -c 'import secrets; print(secrets.token_hex(16))')
fi
write_key() {
    local package=$1 value=$2
    shift 2
    printf '%s' "$value" | "$ADB" "$@" shell -T "run-as $package sh -c 'umask 077; mkdir -p files && cat > files/probe-key.txt'"
    local size
    size=$("$ADB" "$@" shell -T "run-as $package sh -c 'wc -c < files/probe-key.txt'" | tr -d '\r\n[:space:]')
    [[ "$size" == 32 ]] || { echo "Key transfer length invalid on $package" >&2; return 1; }
    echo "PASS: 32-byte key file provisioned for $package"
}
write_key "$KAROO_PKG" "$key" -d
write_key "$PHONE_PKG" "$phone_key" -s "$PHONE"
unset key phone_key
trap - EXIT
echo "Ready: start the phone test, then the Karoo test."
