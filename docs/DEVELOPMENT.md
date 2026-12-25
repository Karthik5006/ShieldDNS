# Building and validating ShieldDNS Mobile

The Android project uses Java, platform views and Android SDK command-line tools. On Linux install Python 3, JDK 21, Android SDK Platform 35, Build Tools 35.0.0 and Platform Tools. Set JAVA_HOME and ANDROID_HOME to the JDK and SDK directories.

```bash
source env.sh
./dev check
./dev integration
```

The first command after setup runs JVM tests, then recreates build/ and packages a test APK. The integration suite also starts temporary TLS and UDP servers bound to IPv4 loopback. Its one-day certificate is trusted only by the test JVM. No public resolver is needed.

## Device checks

Install on a test phone or Android emulator. Launch the app, enable protection and accept the VPN prompt. Leave the default filters on for this check.

```bash
source env.sh
adb install -r build/ShieldDNS-2.7.0-debug.apk
adb shell am start -n app.shielddns/.MainActivity
```

After connecting, run `bash tests/device.sh`. The helper sends nine A queries over IPv4 and nine AAAA queries over IPv6 directly to the virtual VPN resolvers. It checks the response ID, response flag and NXDOMAIN code. No streaming sessions are involved.

Before production distribution, check a physical device on Wi-Fi and cellular with an allowed website, the blocked test names, explicit overrides and VPN disconnect. Test sleep, reboot, network changes, update failure and recovery, custom providers, large fonts and a fresh install on the oldest and latest supported Android releases. Verify that encrypted mode reports failures without downgrading to UDP. Review the VPN disclosure and any distribution channel requirements.

## Production signing

The published preview is debug-signed. Keep production signing credentials under the publisher’s control. Never commit a private key or a password. Set these variables in the release environment or secret manager.

| Variable | Purpose |
| --- | --- |
| SHIELD_KEYSTORE | Absolute path to the signing keystore outside the source tree |
| SHIELD_ALIAS | Alias for the release key |
| SHIELD_STORE_PASSWORD | Keystore password |
| SHIELD_KEY_PASSWORD | Password for the selected key |

Run `./dev release`. It runs the test suites, compiles in D8 release mode, aligns the APK and verifies its v2/v3 signature. The release path requires explicit signing credentials. Compare the resulting certificate fingerprint with the publisher’s known fingerprint before distribution.

```bash
source env.sh
apksigner verify --verbose --print-certs build/ShieldDNS-2.7.0-release.apk
sha256sum build/ShieldDNS-2.7.0-release.apk
```

## Design and resource use

ShieldDNS sets two host routes for its virtual resolvers. Its own process and user-selected bypass packages are excluded. Allowed questions use HTTPS by default. The optional plaintext mode uses a protected UDP socket. A bounded worker pool handles requests. Errors and queue overflow return retryable SERVFAIL. Local blocks synthesize NXDOMAIN. NXDOMAIN received from an upstream resolver alone does not prove a block.

The response parser checks the transaction ID, question, resource lengths and compressed names. Alias matching follows only the requested name’s chain. Alias answers skip the cache so later policy changes take effect. Positive cache hits update the transaction ID and age record TTLs. The cache includes the question, flags and EDNS options in the key and holds at most 1,024 entries.

Activity retains at most 150 timeline rows, 128 groups and 100 domains per group. The service builds activity snapshots for the visible Activity screen and skips app attribution when history is off. Installed apps are enumerated when opening App Bypass.

The bundled snapshot has 179,584 ad, 43,708 tracker and 188 exact exception entries (EasyList + EasyPrivacy + AdGuard DNS filter). The packed ASCII tables and hash slots occupy 7,365,130 bytes on the JVM test. This excludes UI, runtime, networking, cache and transient update allocations.

### Design references

- [RethinkDNS VPN service](https://github.com/celzero/rethink-app/blob/main/app/src/main/java/com/celzero/bravedns/service/BraveVPNService.kt) illustrates resolver routes, socket protection, app exclusions and VPN metering.
- [NetGuard service](https://github.com/M66B/NetGuard/blob/master/app/src/main/java/eu/faircode/netguard/ServiceSinkhole.java) illustrates dual-stack VPN configuration and routing for a full firewall.
- [AdAway](https://github.com/AdAway/AdAway) documents local VPN operation and app exclusions.
- [Android VPN developer guide](https://developer.android.com/develop/connectivity/vpn) describes platform consent and lifecycle.

The mobile UI and domain index build on earlier ShieldDNS work in commit dee81d4. The dual-stack packet codec builds on the supplied ShieldDNS TV source. No external VPN engine is bundled.

## List maintenance

Read [the attribution notice](../assets/FILTERS.txt) for the source URLs, versions and licenses (CC BY-SA 3.0 for EasyList/EasyPrivacy and GPL-3.0 for AdGuard DNS filter). The importer accepts only unconditional whole-domain blocking rules (`||domain^`) and stores unconditional exact exceptions (`@@||domain^` or `@@||domain^|`) separately so narrow subdomain exceptions cannot disable parent ad networks. Membership is checked at DNS label boundaries. The updater stores all three parsed subscriptions and their validators together in a private gzip file (`lists/domain-triple.gz`). A complete validated bundle replaces the in-memory index in one swap.

To regenerate the bundled snapshot, download the source lists to `easylist.txt`, `easyprivacy.txt` and `adguard_dns.txt`, then run the following commands from the repository root.

```bash
source env.sh
mkdir -p build/filters
javac --release 17 -d build/filters src/app/shielddns/{FilterData,DomainCatalog,PackedDomains,InputChecks}.java tools/PackFilters.java
java -cp build/filters app.shielddns.PackFilters easylist.txt easyprivacy.txt adguard_dns.txt assets/filters.bin
./dev test
```

When changing the bundled versions, update the version floors in `FilterUpdates.java`, the attribution notice in `assets/FILTERS.txt` and the documented counts. Existing rules and preferences keep their keys.
