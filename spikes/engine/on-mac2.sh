#!/bin/zsh
# A Gradle job of the spike on test Mac 2: on-mac2.sh <gradle arguments>. Run it through the queue (docs/development.md).
set -uo pipefail
cd ${0:A:h:h:h}
export JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home ANDROID_HOME=$HOME/Library/Android/sdk
export GRADLE_USER_HOME=$HOME/Library/Caches/plain-android-gradle
./gradlew -p spikes/engine --console=plain "$@"
rc=$?
./gradlew -p spikes/engine --stop >/dev/null
df -g $HOME | awk 'NR == 2 { print "free: " $4 " GB" }'
exit $rc
