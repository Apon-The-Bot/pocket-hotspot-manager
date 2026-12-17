# Pocket Hotspot Manager for Android

**Limit Wi-Fi hotspot download and upload speeds per device, track data usage and block clients when they reach a quota.** Pocket Hotspot runs on the rooted Android phone sharing the connection. Guests use their usual Wi-Fi settings. They need no app or account.

[**Download the signed APK**](https://github.com/Apon-The-Bot/pocket-hotspot-manager/releases/latest/download/PocketHotspot-release.apk) · [Release notes and checksums](https://github.com/Apon-The-Bot/pocket-hotspot-manager/releases/latest) · [বাংলা গাইড](docs/guide-bn.md) · [Build from source](docs/build.md)

> **Experimental · Root required.** Tested on a Redmi Note 7 running Evolution X based on Android 17 with Magisk 31.1. Other phones, ROMs and kernels may behave differently. The APK does not root your device. Use it only on a hotspot you administer.

<p align="center">
  <img src="docs/images/overview.png" width="31%" alt="Android hotspot dashboard showing online clients and live traffic">
  <img src="docs/images/devices.png" width="31%" alt="Connected devices, network usage and blocked hotspot clients">
  <img src="docs/images/limits.png" width="31%" alt="Set a 2 Mbps download limit, 1 Mbps upload limit and 500 MB data quota">
</p>

*Screens from the bundled dashboard with sample clients. See [real-device results](docs/testing.md) for measurements.*

## Limit one hotspot device to 2 Mbps

1. On the **host phone**, [verify and install the APK](docs/guide.md#install-and-verify). Open Pocket Hotspot and grant it Magisk Superuser access. No PC is required.
2. Turn on Android’s Wi-Fi hotspot. Connect a guest, then open **Devices → Online**. Pull down from the top to refresh. Check the guest’s Wi-Fi MAC before changing a rule.
3. Tap the device and enable **Manage and meter this device**. Choose **Normal**, or enter **2000** under ↓ Kbps and **1000** under ↑ Kbps.
4. Choose **Unlimited** under Data quota, or set a cap such as **500 MB**. Select **Count uploads too** to count both directions.
5. Tap **Save settings** and wait for **Active**. Check the guest’s transfer before relying on the limit. Set one speed to **0** to leave that direction unlimited.

## What you can control

| Task | Where to find it |
| --- | --- |
| Limit download and upload separately | Devices → choose a client → Speed profile |
| Track usage or set an automatic cutoff | Device controls → Data quota |
| See connected devices, DHCP names and saved nicknames | Devices → Online or Offline |
| View Android’s hotspot block list alongside app blocks | Devices → Blocked |
| Reset a quota or restore access | Device controls → Reset usage or Unblock |
| View daily totals and recent activity | Usage |
| Diagnose a stuck limit, retry or counter gap (v0.8+) | Logs → Problems |
| Pause all rules or change startup behavior | Settings |

## Compatibility and limits

- The app targets Wi-Fi tethering on rooted Android. The package minimum is Android 10. The only verified host is the Redmi Note 7 configuration above. **Root alone does not guarantee support.**
- Requires Android Soft AP information and Linux traffic control with `clsact`, `u32`, policing and priority 1 available. A vendor ROM may restrict callbacks or route traffic around these hooks.
- Up to ten managed MAC addresses can be configured. One guest’s limits were measured with three guests connected. Simultaneous independent throughput on multiple saturated clients and full IPv6 coverage remain unverified.
- Limits use packet policing. Actual throughput can be lower. Quotas can overshoot and may include local traffic. Treat totals as estimates, never as carrier billing records.
- A block in the app can leave Wi-Fi connected. Android hotspot blocks are displayed read-only. A changed private MAC creates a new identity.

[Full user guide and fixes](docs/guide.md) · [বাংলায় ব্যবহারবিধি](docs/guide-bn.md) · [How it works and test results](docs/testing.md) · [Privacy and reporting](SECURITY.md)

## Contribute

[Report a compatibility result or bug](https://github.com/Apon-The-Bot/pocket-hotspot-manager/issues/new/choose). Include the phone model, ROM, Android version, kernel and a short description of what happened. Remove client names, addresses and personal data. For code changes, see the [build and test guide](docs/build.md).

Created by [Apon-The-Bot](https://github.com/Apon-The-Bot). Released under the [MIT License](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md).
