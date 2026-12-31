#!/bin/zsh -f
# Fetches the current Firefox and Firefox ESR from Mozilla, makes the test files with each (make.py), prints them as text, and leaves nothing.
# Refuses before the first start: another server than Mozilla's, a signature that is not Mozilla's, fewer than 22 GB that stay free.
set -u
# Both images and profiles take less than 600 MB.
free=$(/bin/df -m /tmp | /usr/bin/awk 'NR == 2 { print $4 }')
(( free >= 22 * 1024 + 600 )) || { print "refused: $free MB free"; exit 2 }
cd ${0:A:h:h:h} || exit 2
# Of this run alone, and closed to others.
work=$(/usr/bin/mktemp -d /tmp/plain-firefox-files.XXXXXXXX) || exit 2

is_open() { /sbin/mount | /usr/bin/grep -qF "$work/$1/image" }
close() {
  is_open $1 || return 0
  /usr/bin/hdiutil detach -quiet $work/$1/image || { sleep 5; /usr/bin/hdiutil detach -quiet $work/$1/image }
}
finish() {
  close current
  close esr
  if is_open current || is_open esr; then
    print "left behind: $work, an image is open in it"
    return 1
  fi
  [[ $work == /tmp/plain-firefox-files.???????? ]] && /bin/rm -rf $work
  [[ ! -e $work ]] || { print "left behind: $work"; return 1 }
}
trap finish EXIT
trap 'exit 130' INT TERM HUP

# The host alone decides: a "*" would also match a "/" or an "@".
is_mozillas() { [[ $1 =~ '^https://([A-Za-z0-9-]+\.)*mozilla\.org/' || $1 =~ '^https://download-installer\.cdn\.mozilla\.net/' ]] }

make() {  # <name> <Mozilla's name of the product>
  local at=$work/$1 from
  /bin/mkdir $at $at/image || return 1
  from=$(/usr/bin/curl -sfL --proto '=https' --proto-redir '=https' --max-time 300 --max-filesize 250000000 -o $at/firefox.dmg -w '%{url_effective}' "https://download.mozilla.org/?product=$2&os=osx&lang=en-US") || { print "$1: not fetched"; return 1 }
  is_mozillas $from || { print "$1: refused, another server"; return 1 }
  /usr/bin/hdiutil attach -quiet -readonly -nobrowse -noautoopen -mountpoint $at/image $at/firefox.dmg || { print "$1: the image does not open"; return 1 }
  # The team is Mozilla Corporation's, the app is Firefox, and Apple's certificate stands above it.
  if [[ ! -L $at/image/Firefox.app ]] &&
    /usr/bin/codesign --verify --deep --strict -R '=identifier "org.mozilla.firefox" and anchor apple generic and certificate leaf[subject.OU] = "43AQ936H96"' $at/image/Firefox.app; then
    print "$1: signed by Mozilla"
    /usr/bin/python3 -B tools/firefox-fixtures/make.py $at/image/Firefox.app/Contents/MacOS/firefox $at/work $at/files || failed=1
  else
    print "$1: refused, not signed by Mozilla"
    failed=1
  fi
  close $1
  if [[ -f $at/files/made.json ]]; then
    print "FILES $1"
    /usr/bin/tar -cz -C $at/files . | /usr/bin/base64 -b 100
    print "END $1"
  fi
}

failed=0
make current firefox-latest-ssl || failed=1
make esr firefox-esr-latest-ssl || failed=1
finish || failed=1
trap - EXIT
exit $failed
