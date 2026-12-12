# ShieldDNS 2.4.0

Android DNS filtering through a local VPN. The app source, resources and manifest come from the supplied 2.4.0 archive.

## Build

Install Python 3, JDK 21, Android SDK Platform 35, Build Tools 35.0.0 and Platform Tools on Linux. Set JAVA_HOME and ANDROID_HOME, then run `./dev build`.

The build creates and verifies `build/ShieldDNS-2.4.0-debug.apk` using a local debug key. The original release signing script is excluded. Run `./dev devices` to list connected Android devices.
