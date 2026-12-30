# Singbox R

Flutter + prism_ui Android client for the netlab-core kernel
(Felixardian/netlab-core, pure-Rust sing-box rewrite, pinned by SHA in CI).

- Single branch: `ui/prism-ui-migration` (default). The old Compose
  `rust-core` branch was removed 2026-12-31.
- Package `com.sbr.box.rusttest`, formal signing, overlay installs keep config.
- Process separation: VPNService / kernel / TUN run in `:core`, UI separate,
  Binder IPC between them.
- Theme system (工具 → 主题): mode auto/light/dark, pure-black option,
  theme colour presets + custom (default icon blue-mint gradient), colour
  styles, floating/fixed dock, tab animation, liquid glass none/standard/
  extreme, list-icon fill, font and text scaling.
- Full-screen pages, swipe-back one level, home switch is the prism Switch
  at top-right. Config fully visual plus raw JSON editor; node editor
  follows the FlClash add-proxy pattern.
- Memory page reports UI PSS excluding Graphics as the headline, with raw
  TOTAL PSS / Graphics / Swap in detail; `:core` reported separately.

Current build: 2.0.0-rusttest.85 (1085), kernel `cb9e7ed`.
