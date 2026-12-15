# Singbox R

Kotlin + Jetpack Compose + Miuix (0.9.4, pinned) Android client for sing-box,
using the reF1nd core fork (Felixardian/sing-box, branch `SBR`, fork of SagerNet/sing-box):
providers, rule-provider, pre-match, urltest fallback, loadbalance,
network_type, MASQUE, CNS.

Stash-style UI: light grey background, white grouped cards, hairline
separators, right-aligned values, capsule navigation, iOS-green switches.

Package `com.sbr.box` (since compose.12). Note: compose.12 also uses a new
signing key, different from B-box and earlier compose builds — it cannot
install over them; back up your configuration, uninstall the old app, then
install. Data is not migrated.
