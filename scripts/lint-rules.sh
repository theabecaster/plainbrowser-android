#!/bin/zsh
# The source and layer rules (build-logic's SourceRules and LayerCheck): the part of plainLint that compiles nothing. Every lane runs it before it names a head, beside
# lint-contract.sh, which needs no Gradle. It is itself the command of a build job (docs/development.md).
set -euo pipefail
cd ${0:A:h:h}
[[ -n ${JAVA_HOME:-} && -n ${ANDROID_HOME:-} ]] || { print -u2 "lint-rules: set JAVA_HOME and ANDROID_HOME (docs/development.md)"; exit 2 }
exec ./gradlew --no-daemon --console=plain --continue sourceRules checkLayers
