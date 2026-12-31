# Singbox R

Flutter + prism_ui Android client for the netlab-core kernel
(Felixardian/netlab-core, pure-Rust sing-box rewrite, pinned by SHA in CI).

- Single branch: `main` (default). The old Compose
  `rust-core` branch was removed 2026-12-31.
- Package `com.sbr.box.rusttest`, formal signing, overlay installs keep config.
- Process separation: VPNService / kernel / TUN run in `:core`, UI separate,
  Binder IPC between them.
- Theme system (工具 → 主题): mode auto/light/dark, pure-black option,
  theme colour presets + custom (default icon blue-mint gradient), colour
  styles, floating/fixed dock, tab animation, liquid glass none/standard/
  extreme, list-icon fill, font and text scaling.
- Full-screen pages, swipe-back one level. Tap the connection card to start
  or stop, the profile name to select a profile and the pencil to arrange
  cards or install offline location data. Config has a visual and JSON editor.
  The node editor
  follows the FlClash add-proxy pattern.
- Memory page reports UI PSS excluding Graphics as the headline, with raw
  TOTAL PSS / Graphics / Swap in detail; `:core` reported separately.

Current build: 2.0.0-rusttest.88 (1088), kernel `8dc3997`.

## Dashboard data

The offline map uses [Natural Earth](https://www.naturalearthdata.com/about/terms-of-use/)
public-domain land, lakes and urban areas. Rebuild the indexed atlas with
`python3 scripts/build-atlas.py DIR` using the three original 10m zip files
listed at the top of that script. No map tile service is used.

The optional local databases are [City Lite](https://db-ip.com/db/download/ip-to-city-lite)
and [ASN Lite](https://db-ip.com/db/download/ip-to-asn-lite) by
[DB-IP](https://db-ip.com/) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Tap the pencil and choose 下载定位库 to install them in app-private storage.
They are downloaded without sending the exit address to DB-IP. The existing
routed client obtains only the public address via ipify. Coordinates are
estimates. Without a matching local record the map does not invent an exit pin.

The DNS cache viewer needs the companion netlab-core patch on the existing
pinned checkout. It adds the local read-only `ui.dnsCache` Hub method. A
stock kernel still supports clearing via `ui.clearDnsCache`. No DNS queries
are sent for dashboard measurements. The latency is the last completed
transport attempt. The network card uses the running service totals, and the
traffic card uses the daily store. Tab slide moves the two clipped pages
horizontally together. Fade uses a two-stage fade through the background.
