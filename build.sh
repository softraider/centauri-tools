#!/bin/bash
# Build: ./build.sh [gradle tasks]   (default: release APK)
cd "$(dirname "$0")"
export JAVA_HOME=/work/android-toolchain/jdk ANDROID_HOME=/work/android-toolchain/sdk
exec /work/android-toolchain/gradle-9.9.4/bin/gradle "${@:-assembleRelease}"
