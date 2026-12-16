# Privacy and security

Pocket Hotspot uses root to read hotspot state and change traffic rules. Review the source and release signer before granting it access. Use a trusted host with a screen lock. Do not expose the local service through forwarding or a public proxy.

The app uses local Android storage for labels, managed MACs, counters, daily history and events. It reads network diagnostics to identify clients. It does not require a cloud account. Treat exports, screenshots and diagnostic output as private. Clearing app storage removes the local settings and history. Pause enforcement and verify that rules are released first.

For a sensitive issue, use [private reporting](https://github.com/Apon-The-Bot/pocket-hotspot-manager/security/advisories/new) if available. Otherwise open a minimal issue asking for a private contact channel. Keep personal data and sensitive technical details out of public reports.
