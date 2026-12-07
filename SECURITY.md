# Security Policy

## Supported versions

Only the latest released version receives security fixes. Please update before reporting.

| Version | Supported |
|---------|-----------|
| Latest (9.5 A1D1 and newer) | ✅ |
| Older releases | ❌ |

## Reporting a vulnerability

**Please do not open a public issue for security vulnerabilities.**

Instead, report them privately via either channel:

1. **GitHub Security Advisories** (preferred): use the
   [private vulnerability reporting](https://github.com/Bundelldebug/prism-music-android/security/advisories/new)
   form on this repository, or
2. Open a public issue that *only* says "security report submitted" so a maintainer can follow up privately.

Please include:

- A description of the vulnerability and its impact
- Steps to reproduce (POC code welcome)
- Affected versions / components (Android app, Windows PC app, Override transport, Updater, BLE, etc.)

We aim to acknowledge reports within 7 days and to publish a fix or mitigation as soon as practical.
Coordinated disclosure: please give us a reasonable window (default 90 days) before publicizing details.

## Scope notes

Prism is an independent client for third-party services (Spotify, YouTube Music, TIDAL). Vulnerabilities in
those services' own APIs are out of scope — report them to the respective provider.

Security-relevant areas in this codebase that we especially value reports about:

- **Override transport** (LAN/VPN/Tailscale device handoff, `OverrideService.java`) — encrypted payloads,
  HMAC verification, nonce replay protection
- **BLE Override** (`BleOverride.java`) — GATT characteristic exposure
- **`SecureVault`** — local encrypted storage (AES-256-CBC + HMAC-SHA256 envelope)
- **Updater** (`Updater.java`) — APK download integrity and signing-certificate pinning
- Manifest / exported components — unintended exposure of activities, services, or receivers
