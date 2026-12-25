# ShieldDNS for Android

Block advertising and tracking domains across apps without root. ShieldDNS uses Android’s local VPN to check DNS requests on your phone. Video, messages and other app traffic stay on their usual network connection.

**[Download mobile 2.8.0 for testing](https://github.com/Karthik5006/ShieldDNS/raw/refs/heads/main/downloads/ShieldDNS-2.8.0-debug.apk)** · [Screenshots](docs/screenshots) · [Build and verification](docs/DEVELOPMENT.md)

Android 8.0+ · 2.1 MB APK · 223,292 offline list entries · No third-party runtime libraries

<table>
<tr><td><img src="docs/screenshots/home.png" alt="Black theme showing an active shield and request totals" width="240"></td><td><img src="docs/screenshots/activity.png" alt="Activity showing the blocked test requests grouped by service" width="240"></td><td><img src="docs/screenshots/settings.png" alt="Light theme showing appearance and filter settings" width="240"></td></tr>
<tr><th>Shield</th><th>Activity</th><th>Settings</th></tr>
</table>

## Start filtering

1. Install the mobile APK. Android may ask you to allow installation from your browser or file manager. You can revoke that permission afterward.
2. Tap the power button, review the disclosure and approve Android’s VPN request. This replaces any active VPN in the same Android profile. Avoid Android’s “Block connections without VPN” option because ordinary app traffic stays outside this tunnel.
3. Use an app, then open **Activity**. Tap a domain to see how the current rules treat it. **Recent** also shows the matching DNS alias when an alias triggered the block.
4. Open **Rules → Check or add domain** to preview a local decision offline. A rule applies to the named domain and its subdomains. The most specific custom rule wins.

This 2.8.0 preview is debug-signed with a fresh keystore (`SHA-256: d20860...e0a`), different from 2.7.0’s debug key—uninstall 2.7.0 first before installing 2.8.0 (or rebuild locally with your existing `debug.jks` to upgrade in place). It is separate from the TV app. Uninstalling clears settings and rules.

Verify the APK with `sha256sum downloads/ShieldDNS-2.8.0-debug.apk`.

```text
84d29a5effdbf8e4496033b286aa4b8a6fa7575d0bd722bb33497b3148c2ccfb
```

## What gets filtered

- **Local lists** cover advertising, analytics, social trackers and device telemetry. You can change each category in Settings. Dedicated ad servers can be blocked in browsers, games, streaming apps and background services.
- **DNS aliases** are checked when the resolver returns a CNAME chain. If an alias points to a blocked host, ShieldDNS denies the original lookup. Explicitly allowing the original name skips local alias blocking.
- **Shared services** such as video, payments, notifications and sign-in have safeguards. Ads embedded in the same stream or served by the same host as wanted content can still appear. DNS cannot remove interface elements. The optional Prime X-Ray host rule is experimental and enabled by default. No live dedicated X-Ray endpoint was confirmed.
- **Coverage** includes IPv4 and IPv6 UDP DNS sent to the VPN’s virtual resolvers. Android Private DNS, browsers with their own secure DNS, hardcoded resolvers, direct IP connections, other profiles and excluded apps may bypass it. This is a DNS filter with no TCP interception or IP firewall.

## Control and privacy

Choose **Black**, **Dark** or **Light** in Settings. The shield shows counts since the app process started or you last cleared them. A blocked lookup is a DNS decision, and the same ad can cause several lookups. Group names may be inferred from domains. The screenshots use test queries.

Activity is kept in memory. Disable **Keep activity in memory** to erase domain history and retain only counters for future requests. DNS caching is separate. **Activity → Clear** resets history, counters and cached answers. Custom rules, preferences and list updates are stored locally. Android app backup is disabled.

AdGuard DNS is the default provider. Allowed queries go to the selected provider, which sees the hostnames and your network IP address. Alias filtering happens after this lookup. A provider can enforce its own rules even when you allow a host locally. DNS-over-HTTPS is on by default and fails closed. Plain UDP is optional. **Test UDP** sends an unencrypted example.com test to each preset and does not measure HTTPS speed.

The bundled [EasyList, EasyPrivacy, and AdGuard DNS filter snapshot](assets/FILTERS.txt) works immediately. **Settings → Blocklists** shows the active counts and update status. Daily updates request unmetered Wi-Fi and sufficient battery. Android may defer them. Manual updates can use mobile data. Requests to easylist.to and adguardteam.github.io include available cache validators and no activity history or custom rules. Invalid updates leave the existing lists active. When ad or tracker blocking is enabled, ShieldDNS also answers Firefox’s `use-application-dns.net` canary with NXDOMAIN so browsers use your local filter instead of bypassing it.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| No requests appear | Check that the shield is on, history is enabled and the app is absent from App Bypass. Check the app’s own DNS and Android Private DNS. |
| An app stops working | Review recently blocked names and allow only the necessary host. Compare with a different upstream provider. |
| DNS unavailable | Check internet connectivity, sign in to any captive portal, or choose another encrypted provider. |
| Ads still appear | Look at **Activity → Unblocked ads & trackers only**. Avoid blocking shared video or login domains. |

See the [engineering notes](docs/DEVELOPMENT.md) for the test procedure, filter provenance, VPN design references and production signing requirements.
