#!/usr/bin/env bash
# Signs a bundle with the upload key and looks at the result (docs/development.md, "Google Play"). Google signs again what people install.
#   PLAY_UPLOAD_KEY=<base64> PLAY_UPLOAD_PASSWORD=... scripts/play-sign.sh <unsigned.aab> <signed.aab>   the workflow's signing step
#   scripts/play-sign.sh --keychain <unsigned.aab> <signed.aab>                                          on the Mac that has the key
# The key is in a file only while this runs, and the password is on no command line.
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/.." && pwd)
stop() { echo "::error::$1"; exit 1; }
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/play-sign.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
trap 'exit 130' INT TERM HUP
if [[ ${1:-} == --keychain ]]; then
  shift
  store="$HOME/Library/Application Support/Plain/play-upload.p12"
  [[ -f $store ]] || stop "there is no upload key on this Mac: scripts/play-secrets-setup.sh makes it"
  PLAY_UPLOAD_PASSWORD=$(security find-generic-password -a play-upload -s "Plain Google Play upload key" -w 2>/dev/null) || stop "the keychain has no password for the upload key"
else
  for name in PLAY_UPLOAD_KEY PLAY_UPLOAD_PASSWORD; do
    [[ -n ${!name:-} ]] || stop "The secret $name is missing in this environment. The owner runs scripts/play-secrets-setup.sh once"
  done
  store=$work/upload.p12
  printf %s "$PLAY_UPLOAD_KEY" | openssl base64 -d -A > "$store" || stop "PLAY_UPLOAD_KEY cannot be read"
  unset PLAY_UPLOAD_KEY
fi
[[ $# == 2 && -f $1 ]] || stop "usage: play-sign.sh [--keychain] <unsigned.aab> <signed.aab>"
[[ ! -e $2 ]] || stop "$2 is there already"
export PLAY_UPLOAD_PASSWORD
# GitHub's runner brings this Java and names it so. The fallback is the Mac's.
java=${JAVA_HOME_17_X64:-${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}}
[[ -x $java/bin/jarsigner ]] || stop "there is no Java: set JAVA_HOME"
# The tool prints who the key belongs to, so its words stay in the folder that goes.
"$java/bin/jarsigner" -keystore "$store" -storetype PKCS12 -storepass:env PLAY_UPLOAD_PASSWORD -sigalg SHA256withRSA -digestalg SHA-256 \
  -sigfile UPLOAD -signedjar "$work/signed.aab" "$1" upload > "$work/log" 2>&1 || stop "the bundle could not be signed: is the password the key's?"
unset PLAY_UPLOAD_PASSWORD
"$java/bin/jarsigner" -verify "$work/signed.aab" > "$work/log" 2>&1 || stop "the signature does not hold"
grep -q '^jar verified' "$work/log" || stop "the bundle came out unsigned"
python3 -I "$root/scripts/lib/play_bundle.py" same "$1" "$work/signed.aab"
mv "$work/signed.aab" "$2"
echo "signed with the upload key"
