#!/bin/sh
# Read-only snapshot for the primary user on the OPPO Find X9 Pro.
set -eu
adb -d shell '
set -e
user_id=$(am get-current-user)
if [ "$user_id" != 0 ]; then
    echo "Expected primary user 0. No checks performed." >&2
    exit 1
fi
getprop ro.build.display.id
cmd nfc status
printf "Wallet role: "
cmd role get-role-holders --user 0 android.app.role.WALLET
printf "Secure component: "
settings --user 0 get secure nfc_payment_default_component
printf "Foreground preference: "
settings --user 0 get secure nfc_payment_foreground
dumpsys nfc | grep -E "Current (wallet payment|preferred payment|preferred foreground) service:|Wallet role package:" | cut -d "}" -f1 | sed "s/ComponentInfo{//g"
'
