#!/bin/zsh -f
# The owner's one step for the Google Play workflow: the upload key (docs/development.md, "Google Play"). Agents never run it.
#
#   scripts/play-secrets-setup.sh
#
# It asks nothing. Without a key it makes one, with a strong password of its own that goes into this Mac's keychain. Then it sends both to
# GitHub's two environments, by `gh secret set` from its input, which encrypts them before they leave this Mac. No value is shown or
# put on a command line. It stops before it makes or sends anything when one of the environments is missing or open to other branches.
# Run it again at any time: the key that is there is kept and sent again. A key that GitHub holds and this Mac does not is never replaced.
set -euo pipefail
unsetopt xtrace verbose
umask 077
cd "${0:A:h:h}"
die() { print -u2 -r -- "Stopped: $*"; exit 1; }
ENVS=(play-test production)
FOLDER="$HOME/Library/Application Support/Plain"
KEY=$FOLDER/play-upload.p12
BACKUP="$HOME/Documents/Plain upload key (backup)"
ITEM="Plain Google Play upload key"
ACCOUNT=play-upload

for tool in gh security openssl python3; do command -v $tool >/dev/null || die "$tool is not installed."; done
KEYTOOL=${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}/bin/keytool
[[ -x $KEYTOOL ]] || die "there is no Java: set JAVA_HOME."
gh auth status >/dev/null 2>&1 || die "gh is not signed in. Run: gh auth login"
REPO=$(gh repo view --json nameWithOwner -q .nameWithOwner) || die "gh does not know this repository."
for e in $ENVS; do
  GITHUB_REPOSITORY=$REPO python3 -I scripts/lib/play_rules.py environment $e || die "the environment $e is not ready on GitHub. Nothing was made or sent. Tell the lead."
done

password() { security find-generic-password -a $ACCOUNT -s $ITEM -w 2>/dev/null }
opens() { PLAY_PASSWORD=$PASSWORD $KEYTOOL -list -keystore $1 -storetype PKCS12 -storepass:env PLAY_PASSWORD -alias upload >/dev/null 2>&1 }

new=$FOLDER/.new-$$.p12 copy=$BACKUP/.new-$$.p12
trap 'rm -f -- "$new" "$copy"' EXIT
trap 'exit 130' INT TERM HUP
# A run that the power or a kill ended could not take its own away.
for old in $FOLDER/.new-*.p12(N) $BACKUP/.new-*.p12(N); do rm -f -- $old; done

PASSWORD=$(password) || PASSWORD=""
if [[ -f $KEY ]]; then
  [[ -n $PASSWORD ]] || die "the key is there ($KEY), but the keychain has no password for it. Put the password back from your password manager: Keychain Access, name \"$ITEM\", account \"$ACCOUNT\"."
  print -r -- "The upload key is there already. It is kept."
else
  [[ ! -e $BACKUP/play-upload.p12 ]] || die "the key's file is gone, but its backup is there. Copy it from \"$BACKUP\" to \"$FOLDER\" and run this again."
  for e in $ENVS; do
    there=$(gh secret list --env $e --repo $REPO --json name -q '.[].name') || die "GitHub did not say what $e holds. Nothing was made or sent. Run this again."
    [[ $there != *PLAY_UPLOAD_* ]] || die "GitHub holds an upload key already ($e), and this Mac does not have it. Nothing was made or sent: a new key would stop every upload.
Get the first one back, from the Mac that made it or from your password manager:
1. The file play-upload.p12 goes to \"$FOLDER\".
2. Its password goes to Keychain Access, name \"$ITEM\", account \"$ACCOUNT\".
Then run this again. If both are lost: Play Console, App integrity, lets you ask Google for a new upload key. Tell the lead first."
  done
  if [[ -z $PASSWORD ]]; then
    PASSWORD=$(openssl rand -hex 32)
    [[ $PASSWORD =~ ^[0-9a-f]{64}$ ]] || die "no password could be made."
    # By its input: a password among the arguments could be read by every program of this Mac.
    print -r -- "add-generic-password -a $ACCOUNT -s \"$ITEM\" -w $PASSWORD" | security -i >/dev/null 2>&1 || true
    [[ $(password) == $PASSWORD ]] || die "the keychain did not take the password. Nothing was made."
  fi
  mkdir -p $FOLDER
  PLAY_PASSWORD=$PASSWORD $KEYTOOL -genkeypair -keystore $new -storetype PKCS12 -storepass:env PLAY_PASSWORD -alias upload \
    -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 18250 -dname "CN=Plain upload key" >/dev/null 2>&1 || die "the key could not be made."
  opens $new || die "the new key does not open."
  mv -n -- $new $KEY
  print -r -- "A new upload key is made."
fi
opens $KEY || die "the password in the keychain does not open the key."

mkdir -p $BACKUP
if [[ -e $BACKUP/play-upload.p12 ]]; then
  cmp -s -- $KEY $BACKUP/play-upload.p12 || die "the backup in \"$BACKUP\" is another key. Nothing was sent. Tell the lead."
else
  cp -- $KEY $copy && cmp -s -- $KEY $copy && mv -n -- $copy $BACKUP/play-upload.p12 || die "the backup could not be written. Nothing was sent. Run this again."
fi

for e in $ENVS; do
  openssl base64 -A -in $KEY | gh secret set PLAY_UPLOAD_KEY --env $e --repo $REPO >/dev/null || die "GitHub did not take the key for $e. Run this again."
  print -rn -- $PASSWORD | gh secret set PLAY_UPLOAD_PASSWORD --env $e --repo $REPO >/dev/null || die "GitHub did not take the password for $e. Run this again."
done
unset PASSWORD

print
for e in $ENVS; do
  names=(${(f)"$(gh secret list --env $e --repo $REPO --json name -q '.[].name')"})
  for n in PLAY_UPLOAD_KEY PLAY_UPLOAD_PASSWORD; do
    (( ${names[(Ie)$n]} )) || die "$e has no $n. Run this again."
  done
  print -r -- "$e holds: ${(j:, :)names}"
done
print -r -- "
Done. Last thing, for the day this Mac breaks. Put both into your password manager:
1. The file play-upload.p12 from \"$BACKUP\".
2. Its password: open Keychain Access, search \"$ITEM\", tick Show Password.
If both are ever lost: Play Console, App integrity, lets you ask Google for a new upload key."
