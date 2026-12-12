# Source with Bash
sdk="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/.android-dev"
if [[ -d "$sdk/platforms" ]]; then
  export ANDROID_HOME="$sdk"
  export JAVA_HOME="$sdk/jdk"
fi
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/35.0.0:$PATH"
unset sdk
