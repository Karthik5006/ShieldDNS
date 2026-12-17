#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source env.sh
mkdir -p build/device
javac --release 8 -d build/device tests/CheckFilter.java
d8 --min-api 26 --output build/device/query.jar build/device/CheckFilter.class
adb push build/device/query.jar /data/local/tmp/shielddns-query.jar
adb shell CLASSPATH=/data/local/tmp/shielddns-query.jar app_process / CheckFilter
