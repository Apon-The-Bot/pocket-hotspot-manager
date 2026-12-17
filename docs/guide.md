# Pocket Hotspot user guide

[Home](../README.md) · [বাংলা](guide-bn.md) · [Troubleshooting](#troubleshooting)

## Install and verify

Use an already rooted host that you own or administer. The project does not distribute firmware, Magisk or boot images. Keep your own backup and a separate way to access the host during testing.

1. Download **PocketHotspot-release.apk** and **SHA256SUMS.txt** from the [same release](https://github.com/Apon-The-Bot/pocket-hotspot-manager/releases/latest). Only the host needs the APK.
2. Compare the APK’s SHA-256 with the file for that release. On Windows run `Get-FileHash .\PocketHotspot-release.apk -Algorithm SHA256`. On Linux run `sha256sum -c SHA256SUMS.txt` in the download directory.
3. With Android SDK Build Tools, optionally run `apksigner verify --print-certs PocketHotspot-release.apk`. The v0.7.0 signer certificate SHA-256 is `405a9f2ed8d8403f8a55ad0db8d4b7e2cf74fbee6900b2ab2ccc8f68321bcab2`. Stop if verification fails.
4. Open the APK on the host. If Android asks, permit installation for the chosen installer and turn that permission back off afterwards. The app name is **Pocket Hotspot** and package ID is `bd.phm.pocket`.
5. Open the app while unlocked. Review and grant Superuser to **Pocket Hotspot** in Magisk. Leave unrelated apps and Android Shell unchanged. Keep the foreground service running while managing traffic.
6. Enable Wi-Fi hotspot in Android Settings. Connect a second device and tap **Refresh**. A working setup shows **Hotspot on** and the guest in **Devices → Online**. **Idle** is normal until a client is managed.

## Recognize a guest

On Overview or Devices, pull down from the top or tap Refresh. Wait for **Updated**. Online means associated with Wi-Fi, even if the guest is idle or blocked by an app rule. Checking means the app cannot confirm the list yet. Recent unsaved entries can disappear after a service restart.

Compare the MAC in the guest’s details for this particular network. A nickname overrides the detected DHCP name. Clear the nickname to use the detected name again. When a name is unavailable the app shows a MAC suffix. Search accepts a nickname, hostname, MAC or IP.

## Choose a speed

Select the guest, enable **Manage and meter this device**, then choose a profile or enter whole Kbps. Directions are from the guest’s perspective. Each direction accepts 0 or 10–100000 Kbps.

| Goal | ↓ Kbps | ↑ Kbps |
| --- | ---: | ---: |
| Meter without a speed cap | 0 | 0 |
| Cap downloads at 2 Mbps | 2000 | 0 |
| Cap uploads at 512 Kbps | 0 | 512 |
| Cap both directions | 2000 | 1000 |

Save and wait for **Active**. Test each direction on the guest. A 2000 Kbps limit is approximately 250 kB/s before overhead. Presets edited under Settings affect future selections. Disable management and save to release one guest’s app rules.

## Checking a video stream in v0.9

Under Devices, compare **Limit**, **Before limit** and **Passed** for an online, limited guest. Before limit measures offered traffic at the Wi-Fi filter, including packets dropped there. Passed measures traffic admitted by the filter and feeds the usage counter. A dash means a measurement is unavailable. Neither number measures the mobile carrier bill.

Short bursts can pass above the average. Observe sustained activity over a minute. A player may switch to lower quality or play buffered video without pausing. On downloads, the host can already have received the extra data before dropping it.

## Quotas, blocking and resets

- Choose a quota in decimal MB or GB. Zero means unlimited. **Count uploads too** switches from downloads alone to combined usage. Previously recorded usage counts toward an edited quota.
- **Reset usage** starts the device total over while retaining the quota and daily history. It leaves any manual block in place. **Unblock & remove quota** clears the exhausted quota.
- **Block network traffic** drops matched traffic. The client can remain associated. To clear an Android block, use the phone’s own hotspot settings. Check both block sources if access has not returned.
- Never test blocking on your only management connection. **Settings → Enforce saved policies** pauses or resumes all app rules. Paused usage is not recorded.

## Restart, update or remove

In Android builds from 0.10.0, open **Settings → Touch feedback** to test or disable short vibrations. This preference applies only to Pocket Hotspot. The dashboard follows reduced motion settings. Background scans are silent.

**Start after reboot** defaults to on. After the first unlock the service can reapply saved policies when root and tethering are available. Turn the hotspot back on yourself if needed. Recheck the status after a ROM update.

Install newer releases from the same signing key over the existing app. A development APK and the public APK use different signing keys. If Android reports a signature conflict, record your settings first. Uninstalling deletes the local database. Before removing the app, disable enforcement, wait for Idle and verify guest connectivity. Then revoke the app’s root permission and uninstall.

## Diagnostics in v0.8

Open **Logs** or tap **View logs** on a warning. Check the interface, connected and managed counts, retry count, last scan and last traffic sample. **Problems** filters the latest 150 local events. **All events** includes successful installs and changes. Device names and addresses can appear in activity entries. Redact them before sharing.

A priority conflict can mean an earlier process left filters behind. The engine checks paired handles, directions, Ethernet masks, saved MACs and action types before reclaiming matching rules. Unknown rules stay in place. If retries continue, check other traffic managers. Never flush system filters.

A counter gap refers to historical usage. After recovery, **Acknowledge gap** dismisses the warning without clearing totals, quotas or event history. Missed bytes cannot be reconstructed.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| Hotspot off or no clients | Enable Wi-Fi tethering, connect a guest and refresh. USB tethering alone is insufficient. |
| Checking or wrong identity | Compare with Android’s hotspot list, check the current private MAC and refresh. Avoid applying rules to an uncertain identity. |
| Root warning | Verify the app grant in Magisk after unlocking. Reopen the app. |
| Missing clsact, priority in use or unsupported filter | Stop applying rules. Do not flush system filters. Report the exact message and kernel version. |
| Limits appear ineffective | Check Active, directional values and guest MAC. Test one client at a time. Hardware offload or vendor routing can affect coverage. |
| Usage gap or stale rules | Pause enforcement. If cleanup failed, avoid further changes and plan a normal reboot with alternative connectivity. Counters may be incomplete. |
| App stops after reboot | Check Start after reboot, first unlock, root access, vendor background restrictions and Wi-Fi hotspot state. |

[Report a problem](https://github.com/Apon-The-Bot/pocket-hotspot-manager/issues/new/choose) with identifying information removed.
