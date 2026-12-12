# ShieldDNS

ShieldDNS filters DNS requests on Android 8.0 and later. It uses Android’s local VPN interface to check domains against blocklists and your own rules. You can choose a DNS provider, review recent requests and adjust filtering without root access.

**[Download the 2.4.0 debug APK](https://github.com/Karthik5006/ShieldDNS/raw/refs/heads/main/downloads/ShieldDNS-2.4.0-debug.apk)** · [Download all four screenshots](https://github.com/Karthik5006/ShieldDNS/raw/refs/heads/main/downloads/ShieldDNS-2.4.0-screenshots.zip)

This test build is debug-signed. Installation and launch were verified on an Android 9 emulator. Before installing, you can compare the APK’s SHA-256 checksum with the value below.

```text
a05e2d300770622db697120309331b80d236e19c4c3b4d6e149202dba21b907e
```

## Screenshots

| Shield | DNS providers | Activity | Settings |
| --- | --- | --- | --- |
| ![Disconnected shield and query counts](docs/screenshots/home.png) | ![DNS provider selection](docs/screenshots/dns.png) | ![Activity filters before the first request](docs/screenshots/activity.png) | ![Connection and filtering options](docs/screenshots/settings.png) |

## Get started

1. Open the APK on your Android device. If prompted, allow your browser or file manager to install this app. You can revoke that permission afterward.
2. Open **DNS** and select a provider. In **Settings**, review DNS-over-HTTPS and the filters for ads, trackers, social trackers and device telemetry.
3. Tap the shield and approve Android’s VPN request. Android generally allows one active VPN per profile, so connecting may disconnect another VPN.
4. Open a website, then check **Activity** for blocked, allowed and cached requests. If an app stops working, review its recent blocked domains and allow only the specific host it needs.

Android may reject a downgrade or an APK signed with a different key. Uninstalling the existing app clears local settings and rules.

## Privacy and limitations

The local VPN handles DNS filtering. It does not hide your public IP address. Your selected resolver can see the queries forwarded to it. DNS-over-HTTPS encrypts those queries in transit to the resolver.

DNS filtering works at the domain level. Ads and videos can share a hostname, so blocking a media domain such as `googlevideo.com` can interrupt playback. Apps that use their own encrypted resolvers may bypass filtering.

## Build from source

On Linux, install Python 3, JDK 21, Android SDK Platform 35, Build Tools 35.0.0 and Platform Tools. Set `JAVA_HOME` and `ANDROID_HOME` to your JDK and SDK directories.

```bash
git clone https://github.com/Karthik5006/ShieldDNS.git
cd ShieldDNS
./dev build
```

The build script creates and verifies `build/ShieldDNS-2.4.0-debug.apk` with a local debug key. A locally signed APK will have a different checksum.

To test on an emulator or a device with USB debugging enabled, connect one device and run

```bash
source ./env.sh
./dev devices
adb install -r build/ShieldDNS-2.4.0-debug.apk
```
