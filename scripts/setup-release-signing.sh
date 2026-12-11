#!/usr/bin/env bash
# One-time setup: creates the Leviro Ringer release key and stores it in this repository's
# GitHub Actions secrets, where .github/workflows/release.yml reads it.
#
#   bash scripts/setup-release-signing.sh [keystore path]
#
# The password is typed here and goes only to keytool and to GitHub. Keep the keystore file and
# the password safe: every future update of the installed app must be signed with this key.
set -euo pipefail

KEYSTORE=${1:-$HOME/.config/leviro/leviro-release.p12}
ALIAS=leviro
KEYTOOL=${KEYTOOL:-$(command -v keytool || true)}

[ -n "$KEYTOOL" ] || { echo "keytool not found. Install JDK 17 or set KEYTOOL=/path/to/keytool." >&2; exit 1; }
command -v gh >/dev/null || { echo "GitHub CLI (gh) not found." >&2; exit 1; }
REPO=$(gh repo view --json nameWithOwner -q .nameWithOwner)
if [ -e "$KEYSTORE" ]; then
    echo "$KEYSTORE already exists. Refusing to replace a release key." >&2
    exit 1
fi

read -rsp "New release key password (at least 12 characters): " LEVIRO_PW; echo
read -rsp "Repeat the password: " repeat; echo
[ "$LEVIRO_PW" = "$repeat" ] || { echo "The passwords differ." >&2; exit 1; }
[ ${#LEVIRO_PW} -ge 12 ] || { echo "The password is shorter than 12 characters." >&2; exit 1; }
export LEVIRO_PW

mkdir -p "$(dirname "$KEYSTORE")"
umask 077
"$KEYTOOL" -genkeypair -storetype PKCS12 -keystore "$KEYSTORE" -alias "$ALIAS" \
    -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Leviro Ringer" \
    -storepass:env LEVIRO_PW -keypass:env LEVIRO_PW

base64 -w0 "$KEYSTORE" | gh secret set LEVIRO_KEYSTORE_BASE64 -R "$REPO"
printf %s "$LEVIRO_PW" | gh secret set LEVIRO_KEYSTORE_PASSWORD -R "$REPO"

echo
echo "Release key created: $KEYSTORE"
"$KEYTOOL" -list -v -keystore "$KEYSTORE" -storepass:env LEVIRO_PW -alias "$ALIAS" | grep -m1 'SHA256:'
echo "Secrets set on $REPO: LEVIRO_KEYSTORE_BASE64, LEVIRO_KEYSTORE_PASSWORD"
echo "Back up $KEYSTORE and its password outside this computer."
