# ShieldDNS

ShieldDNS filters DNS requests on Android 8 and newer using a local VPN. It includes offline advertising and tracking lists, per-app bypass, custom domain rules and DNS over HTTPS.

<img src="docs/home.png" alt="Protection dashboard" width="240"> <img src="docs/activity.png" alt="Recent DNS requests" width="240">

## Development

In Bash, run `./dev check` to test the DNS codec, cache, domain categories and feed parser, compile the app, sign it with a local test key, and verify the signature. Use `./dev test` or `./dev build` for individual steps. The build recreates the build directory.

The workspace setup optionally uses a JDK and Android SDK in ../.android-dev. Run `source env.sh` to use javac, aapt2, apksigner and adb directly. On another Linux x86-64 computer, install Python 3, JDK 21, Android SDK Platform 35, Build Tools 35.0.0 and Platform Tools. Set JAVA_HOME and ANDROID_HOME to the JDK and SDK roots. Run `bash dev check` if the executable bit was lost during extraction.

## Device smoke test

Use a test phone with USB debugging authorized or a running emulator on Android 8.0 or newer. Run these commands on the machine connected to it.

```bash
source env.sh
adb devices -l
adb install -r build/ShieldDNS-2.6.0-debug.apk
```

Open ShieldDNS, start protection and approve Android's VPN prompt. Check an allowed domain and a domain on the active blocklist using a browser with its own secure DNS disabled. Stop protection and confirm normal resolution resumes. This manual check covers Android routing and VPN permissions beyond the JVM tests.

Keep debug.jks private and local. It is for testing only. A differently signed installation cannot be updated with this APK. Use a separate test device or emulator to avoid losing existing data.

## ShieldDNS 2.6.0

Select Black, Dark or Light in Settings. Black uses a pure black background, Dark a charcoal background, and Light a white background. Tap the power symbol to start filtering. Tap the shield to stop.

- The Shield tab shows counts since process start or the last clear. Tap a number to see its corresponding requests. Cached lookups are separate from allowed requests. Blocked includes local denials and recognized zero-address answers. Ordinary NXDOMAIN responses count as forwarded requests because they may simply indicate an unknown name.
- Rules apply to the named domain and its subdomains. A more specific custom rule takes priority. Allowing a domain only skips local lists. The selected resolver still applies its own policy.
- Encrypted DNS stays on HTTPS. A provider outage can prevent name resolution. Use a different provider if this happens. Test UDP explicitly probes each preset over plain UDP with example.com and does not measure HTTPS latency.
- The app handles Android IPv4 UDP DNS on its local VPN route. Apps using their own resolver, Android Private DNS, and bypassed apps may not appear. App and service labels can be inferred from domains.
- Activity keeps the most recent 150 timeline rows and up to 128 groups with 100 recent domains each. Clearing activity also empties the answer cache.

## Cross-app filtering

Under Activity, select **Unblocked ads & trackers only** to review allowed or cached matches across all filtered apps. Groups shows the latest result per domain, and Recent shows individual requests. Tap a domain for its current local decision. The result badge records the observed outcome at query time. Each request keeps its category from lookup time. A group shows the most recent category for each domain. Rule details show the current policy. A match cannot prove that a specific advertisement appeared.

Known media, payment, notification and account services are marked Essential. Unknown means there is insufficient information to label the hostname. Both prompt for a second tap before a manual block. A named tenant of a multi-use service can still be classified as advertising or tracking. A DNS rule affects the hostname and its subdomains across the device. It cannot target a URL, block only the advertising portion of a shared stream, or override an upstream provider's decision.

### Filter lists and updates

The APK includes 47,834 EasyList ad entries and 43,010 EasyPrivacy tracker entries, plus a smaller built-in catalog. Advertising and Analytics & trackers control the two imported categories independently. Both inherit the old combined switch on upgrade. Social Trackers and Device Telemetry have independent switches for their built-in categories. To change a decision, use Rules. For attribution and license details, see assets/FILTERS.txt.

Tap Settings → Blocklists for the counts, update history, automatic checks and manual refresh. Automatic checks are on by default. Android schedules daily checks with battery-not-low and unmetered Wi-Fi constraints. On Android 8 the job requests an unmetered connection and checks Wi-Fi at execution. Battery-saving restrictions may defer a job. Update now can use mobile data. List requests go to easylist.to over HTTPS. The server sees the connection IP address, and the requests contain no DNS history or personal rules. After the first successful update, later checks send available ETags and Last-Modified values. A 304 response reuses the corresponding local list. Both lists must validate before replacing the private gzip cache in filesDir/lists and publishing the new in-memory index. The VPN stays connected. Smaller-than-expected or older feeds are rejected. A failed update leaves the previous lists active. Disabling updates keeps installed rules.

### Reproducing the packaged data

Use the two upstream text files described in assets/FILTERS.txt. The packaged versions are listed there. Newer versions will have different counts. When preparing a newer bundled snapshot, update the version floors in FilterUpdates.java and the attribution notice.

```bash
source env.sh
mkdir -p build/filters
javac --release 17 -d build/filters src/app/shielddns/{FilterData,DomainCatalog,PackedDomains,InputChecks}.java tools/PackFilters.java
java -cp build/filters app.shielddns.PackFilters easylist.txt easyprivacy.txt assets/filters.bin
```

To supplement the offline snapshot during packaging, append two additional file paths (ads first and trackers second) to the PackFilters command. Each file contains one ASCII hostname per line. Blank lines and # comments are accepted. A later subscription update replaces this snapshot. Use Rules for permanent local overrides.

Only plain domain anchors of the form `||host.example^` are considered. The importer excludes hostname exception conflicts, shared service namespaces, paths, cosmetic rules, wildcards, and conditional blocking rules. These adaptations cannot reproduce all browser extension behavior.

## Local filter integration check

On a disposable Android emulator, launch ShieldDNS, enable all four filtering switches, and connect protection. Use a clean test profile without manual overrides. Run the following from the project directory with that emulator as the only ADB target. The check sends six synthetic requests directly to the local VPN address and expects NXDOMAIN.

```bash
source env.sh
mkdir -p build/probe
javac --release 8 -d build/probe tests/CheckFilter.java
d8 --min-api 26 --lib "$ANDROID_HOME/platforms/android-35/android.jar" --output build/probe/CheckFilter.jar build/probe/CheckFilter.class
adb push build/probe/CheckFilter.jar /data/local/tmp/CheckFilter.jar
adb shell 'CLASSPATH=/data/local/tmp/CheckFilter.jar app_process /system/bin CheckFilter'
```

Check that the blocked counter increased by six. This check does not require an external resolver.
