# RelayGate

RelayGate is an Android VPN hotspot sharing and companion tunneling app. It lets a phone share its active VPN connection, mobile data, or Wi-Fi uplink with nearby devices over hotspot or Wi-Fi Direct without root access.

## 1. Core Operating Modes

### Host Gateway Mode

Turn your phone into a local proxy and encrypted DNS gateway for connected devices.

- **HTTP/HTTPS Proxy Bridge** (`:8080` by default) handles TLS tunneling via `CONNECT`, serves a built-in `proxy.pac` auto-configuration script, and provides a setup portal link.
- **SOCKS5 Proxy Bridge** (`:1080` by default) provides an RFC 1928 TCP relay with support for IPv4, IPv6, and domain names. It works with gaming, native TCP apps, and speed tests.
- **Built-In Wi-Fi Direct Hotspot** (`192.168.49.1`) creates a private Wi-Fi Direct group with a customizable SSID suffix, custom passphrase, and one-tap QR code sharing. It can be used when carrier tethering is restricted.
- **Upstream VPN Chaining and Socket Pinning** pins outbound proxy sockets to the active VPN interface or forwards traffic through local SOCKS5 or HTTP ports exposed by Clash, V2Ray/Xray, Sing-box, or Orbot.
- **Zero-Config Discovery and Self-Test** provides optional WPAD/mDNS (`_wpad._tcp`) advertising, UDP host beacons, local proxy health monitoring, and one-tap diagnostics with quick fixes.

### Client Mode

Connect a second Android phone or tablet through a RelayGate host using Android's `VpnService`.

- **Auto-Discovery and Background Host Watch** finds Wi-Fi Direct and hotspot gateways automatically. You can also enter a host IP address and port manually. The client disconnects when the host goes offline and can reconnect automatically when it returns.
- **Flexible Port Selection** lets you enable any combination of HTTP/HTTPS, SOCKS5, and Private DoH for full TCP and DNS routing or lightweight web proxying.
- **Trusted Hotspot Auto-Handshake** starts the client VPN tunnel when you join a trusted host hotspot. You can optionally trust Wi-Fi Direct networks matching `DIRECT-xx-RelayGate`.
- **VPN Data Handling and Leak Controls** include a configurable tunnel MTU of **1280–1500 bytes** with automatic TCP MSS alignment, strict IPv6 leak blocking, private LAN subnet bypass, and fast QUIC-to-TCP failover. You can also set session data caps of **250 MB–5 GB**, enable data saver on metered hotspots, use Always-On VPN, or flush the DNS cache with one tap.
- **Per-App Split Tunneling** offers three options.
  - **Route All Apps** through the host tunnel.
  - **Exclude Selected Apps** for cases such as banking or local network casting.
  - **Only Selected Apps** use the host tunnel.

## 2. Privacy, DNS, and Security

- **Private DNS-over-HTTPS (DoH) Bridge** (`:5353` by default) accepts local DNS queries over UDP and TCP and forwards them over pooled HTTP/2 DoH connections. Supported resolvers include Cloudflare, Google, Quad9, AdGuard, NextDNS, and custom DoH URLs with bootstrap IPs. Options include **Strict Force DoH**, pinned backup resolver failover, and resolver latency benchmarking.
- **Ad and Tracker Privacy Shield** blocks ad and telemetry domains at the DNS, HTTP, and SOCKS5 layers and supports custom blocklists.
- **Per-Domain Routing and Speedtest Presets** let you bypass selected domains or force them through SOCKS5. Quick presets are available for Ookla Speedtest and Fast.com.
- **VPN Kill Switch and Warn-Only Mode** let you choose what happens when the host VPN drops. The kill switch blocks hotspot traffic. Warn-Only mode keeps clients connected and displays a warning banner.
- **IP/MAC Access Control and Proxy Authentication** support allowlists and blocklists by IP or resolved MAC address, plus optional username and password authentication for HTTP and SOCKS5 proxies.
- **Encrypted Audit Vault** offers optional local connection and DNS logging with AES-256-GCM encryption, a SHA-256 chain for tamper-evident verification, trend views, and CSV export.

## 3. Performance, Monitoring, and Power

- **NIO Selector Data Plane and Pooled Buffers** use non-blocking socket I/O, direct buffer pooling, and a configurable memory limit for handling backpressure. The **RAM Health** dialog shows live usage and provides a trim control.
- **Live Monitor and Fair QoS** show throughput sparklines, RX/TX breakdowns, and per-device usage in donut and bar charts. Optional Fair QoS supports **High**, **Normal**, and **Low** device priorities and offers **Max Throughput** and **Balanced RAM** profiles.
- **Auto-Tuning Engine** adjusts buffers, QoS, DoH resolver selection, and client MTU for stability. Turning it off automatically restores the previous settings from a snapshot.
- **Adaptive Screen-Off Standby** switches between active boost, eco idle while tunneling, and deep standby while waiting for activity with the screen off. An optional timer puts an idle gateway into standby.
- **Built-In Speed Test** measures throughput across tunnel routes.
- **Android Quick Settings Tile** lets you toggle RelayGate from Quick Settings.
- **Adaptive Interface** offers Material You and pitch-black AMOLED themes, **60 Hz**, **90 Hz**, **120 Hz**, and **Adaptive** refresh-rate options, phone and tablet layouts with a two-pane view, and an integrated searchable Feature Guide and Settings Hub.

## 4. Typical Use Cases

- **Share a phone VPN without root.** Android's built-in hotspot normally bypasses the phone's VPN. RelayGate lets laptops, tablets, smart TVs, consoles, and other phones route traffic through the host VPN over hotspot or Wi-Fi Direct.
- **Set up phone-to-phone VPN sharing.** Run Host Gateway Mode on the phone with cellular or VPN access and Client Mode on a second Android device. With **Route All Apps** enabled, apps on the client can use the tunnel without manual system proxy setup.
- **Use Wi-Fi Direct when standard tethering is limited.** Create a Wi-Fi Direct hotspot at `192.168.49.1` and share its credentials with a QR code.
- **Manage privacy and bandwidth on a travel hotspot.** Enforce DoH, block trackers, limit access by IP or MAC address, cap session data usage, and use Fair QoS to keep one device from saturating the connection.
- **Chain traffic through another proxy or VPN app.** Forward hotspot client traffic through local ports exposed by V2Ray, Xray, Sing-box, Clash, or Orbot.
