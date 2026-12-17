# Architecture and real-device results

[User guide](guide.md) · [Build and test](build.md)

## How a rule reaches the hotspot

1. The bundled React and TypeScript dashboard talks to the Android app through a WebMessagePort. The app also maintains a loopback HTTP service. The administration screen stays on the host phone.
2. A short-lived Android helper reads the tethered Soft AP callback. The service cross-checks the client count and looks for DHCP names on the current access point. An identity mismatch in an earlier driver-based implementation led to this change.
3. SQLite stores selected MAC addresses, nicknames, speed settings, usage, quotas and recent events. The engine applies rules to managed devices. Android’s own block list is read separately.
4. The current engine uses Linux `tc` on the Wi-Fi AP’s existing `clsact` hook. Source MAC on ingress represents guest upload. Destination MAC on egress represents guest download. Excess packets can be dropped, reducing TCP throughput below the configured limit.
5. The normal counter wait is two seconds. Near a quota it drops to 150 ms plus processing time. The engine switches the affected client to drop rules when the threshold is detected. Traffic can pass during sampling and rule updates.

## Observations on the test host

Redmi Note 7 (lavender), Evolution X Android 17, Magisk 31.1. One physical Wi-Fi guest was used during the speed experiment. The data below comes from earlier engineering builds. It is not a benchmark of every release or hardware combination.

| Early directional trial | Download Mbps | Upload Mbps |
| --- | ---: | ---: |
| Limits removed | 10.34 | 5.31 |
| 2 Mbps download only | 1.67 | 7.31 |
| 1 Mbps upload only | 7.12 | 0.59 |
| Both limits | 1.69 | 0.51 |

- **Quota trial, v0.3.** With a 1 MB combined quota, the threshold event reported 1,005,744 bytes down and 22,118 up. The next request received zero bytes. After reset, a 10,000-byte probe completed. Test records were in memory.
- **Identity and blocks, v0.6.** The phone’s system list, DHCP name and displayed online client agreed. The Android block appeared in the Blocked filter. A swipe triggered a fresh scan.
- **Startup, v0.7.** The service started via the boot receiver after unlock. Wi-Fi hotspot needed manual activation. Discovery worked again. No active speed or quota rule was present during this restart.
- **Isolated checks.** Android instrumentation exercised SQLite quota/reset/history and separate kernel tests with a second unmatched identity. Browser tests use synthetic records.

## Multi-client recovery in v0.8

Three physical guests were associated and two saved profiles were managed. The phone showed four installed filters. During a 12-second observation, a guest with 256 Kbps down and 128 Kbps up passed about 235 Kbps down and 100 Kbps up at the meter. Both police actions dropped excess packets. The other managed profile was idle. This verifies one limited client while multiple clients were connected.

The isolated Android suite also installed three pairs in a disposable network namespace, simulated controller loss, recovered matching pairs and refused an unrelated set of MACs. The UI test checks the Problems filter. Historical counter gaps remain visible until acknowledged.

## Limits of the evidence

Two simultaneous saturated clients with separate limits, other ROMs, full IPv6 coverage, offload paths, battery impact and long-running counter accuracy are unverified. Local traffic can count. The meter covers managed clients only. Interrupted service, a MAC change or missing counters can leave gaps. No billing accuracy or exact cutoff is promised.

The C meter and trial shell script are historical experiments. The app packages `android/network-engine/manage.sh` for enforcement. Device-specific backup and image verification scripts are research tools for one lavender build. They are outside the app installation process.
