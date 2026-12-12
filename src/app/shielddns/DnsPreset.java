package app.shielddns;

import java.util.Arrays;
import java.util.List;

/**
 * Built-in DNS resolvers with IPv4 and encrypted DoH endpoints.
 */
public final class DnsPreset {
    public final String id;
    public final String name;
    public final String tag;
    public final String description;
    public final String primaryIp;
    public final String secondaryIp;
    public final String dohUrl;
    public final int badgeColor;

    public DnsPreset(
            String id,
            String name,
            String tag,
            String description,
            String primaryIp,
            String secondaryIp,
            String dohUrl,
            int badgeColor) {
        this.id = id;
        this.name = name;
        this.tag = tag;
        this.description = description;
        this.primaryIp = primaryIp;
        this.secondaryIp = secondaryIp;
        this.dohUrl = dohUrl;
        this.badgeColor = badgeColor;
    }

    public static final List<DnsPreset> BUILT_IN = Arrays.asList(
            new DnsPreset(
                    "adguard",
                    "AdGuard DNS",
                    "Privacy",
                    "Blocks trackers, telemetry, and phishing domains.",
                    "94.140.14.14",
                    "94.140.15.15",
                    "https://dns.adguard-dns.com/dns-query",
                    0xFF10B981),
            new DnsPreset(
                    "mullvad_adblock",
                    "Mullvad DNS",
                    "No-Log",
                    "Zero-logging resolver filtering trackers and telemetry.",
                    "194.242.2.3",
                    "194.242.2.3",
                    "https://adblock.dns.mullvad.net/dns-query",
                    0xFF38BDF8),
            new DnsPreset(
                    "controld_ads",
                    "Control D",
                    "Security",
                    "Anycast DNS filtering trackers and malicious hosts.",
                    "76.76.2.2",
                    "76.76.10.2",
                    "https://freedns.controld.com/p2",
                    0xFFA78BFA),
            new DnsPreset(
                    "quad9",
                    "Quad9",
                    "Malware",
                    "Blocks known malware, phishing, and spyware domains.",
                    "9.9.9.9",
                    "149.112.112.112",
                    "https://dns.quad9.net/dns-query",
                    0xFFF59E0B),
            new DnsPreset(
                    "adguard_family",
                    "AdGuard Family",
                    "Family",
                    "Filters adult content and enforces SafeSearch.",
                    "94.140.14.15",
                    "94.140.15.16",
                    "https://family.adguard-dns.com/dns-query",
                    0xFFEC4899),
            new DnsPreset(
                    "cloudflare_fast",
                    "Cloudflare 1.1.1.1",
                    "Fast",
                    "Low-latency privacy resolver.",
                    "1.1.1.1",
                    "1.0.0.1",
                    "https://cloudflare-dns.com/dns-query",
                    0xFFFB923C),
            new DnsPreset(
                    "cloudflare_family",
                    "Cloudflare Family",
                    "Family",
                    "Blocks malware and adult domains.",
                    "1.1.1.3",
                    "1.0.0.3",
                    "https://family.cloudflare-dns.com/dns-query",
                    0xFF60A5FA)
    );

    public static DnsPreset findById(String id) {
        if (id != null) {
            for (DnsPreset p : BUILT_IN) {
                if (p.id.equals(id)) return p;
            }
        }
        return BUILT_IN.get(0);
    }
}
