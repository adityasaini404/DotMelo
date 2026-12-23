# Security Policy

## Reporting a Vulnerability

If you discover a security issue in DotMelo (such as unsafe intent handling, WebView isolation flaws, or data leakage), please report it privately instead of opening a public issue:

- **Email**: adityasaini.coder@gmail.com
- **GitHub Security Advisories**: Open a private advisory in the repository's **Security** tab.

Please allow up to 72 hours for an initial acknowledgment.

## Safe Open-Source Hygiene

- DotMelo includes **no analytics SDKs, ad networks, or crash-telemetry uploads**.
- Keystores, API secrets, and local SDK paths are ignored by `.gitignore`.
- All WebView fallback sessions run ephemeral extraction with third-party script isolation and release on finish.
