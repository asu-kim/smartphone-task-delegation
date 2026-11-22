#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
export JAVA_HOME="${STUDIO_JDK:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
exec ./gradlew --console=plain "$@"
