# v1.3 radio diagnostics

The diagnostic feature is read-only and deliberately separates carrier override status, status-bar icon policy, observed physical channels, and actual traffic. It does not claim to unlock NR-CA or modify modem NV / UE capabilities.

## A/B procedure
1. Restore carrier defaults explicitly, then authorize a standalone read-only capture in A. Keep the same mobile-data SIM, location, server and radio conditions.
2. Switch off Wi-Fi and VPN and immediately run the same mobile speed test during the 60 s window.
3. Apply the intended Pixel IMS configuration and start the guardian. Capture B using that authorized session; repeat the same speed test.
4. Share the two bounded JSON reports only after reviewing them. A/B labels are user-selected, not proof that a configuration is default. Configuration is read at start and end.
5. Repeat on China Mobile and China Telecom independently. Compare simultaneous NR serving records and their known total downlink bandwidth, RAT evidence, cached signal values, configuration, and transport. The initial callback can be cached; no callback, empty lists, unknown role and unknown bandwidth are not evidence of unsupported carrier aggregation. LTE primary + NR secondary is not NR+NR CA. Multiple NR records are evidence, not a capability guarantee. Peak device-wide mobile Rx is not a controlled speed-test result and may include other apps or SIMs.

Android 12+ only. The platform's physical-channel listener requires READ_PRECISE_PHONE_STATE or carrier privileges. Availability depends on the authorized session, firmware and radio HAL. Android 13+ requests no location data. No cell IDs, ARFCN, IMEI, IMSI, ICCID, phone number, IP, precise location or raw dumps are collected. Reports remain local until the user explicitly shares them. The app preserves its original carrier-config/guardian behaviors. Standalone capture does not apply or revert configurations; if the authorization dies when Wi-Fi is disabled it will be incomplete.

## Release verification gate
- Build, JVM tests and lint; verify release shrinker.
- Pixel / China Mobile: defaults and guarded settings, data-only speed test, compare reports; inspect unknown/error cases; verify guardian still operates normally.
- China Telecom: same A/B on the affected Pixel and ideally comparative Samsung measurements.
- No claimed throughput improvement until measured. No speculative modem writes.

## v1.3.1 n79 experiment

The optional n79 one-shot network scan is separate from A/B and requires an active guardian, Android 13+, user-granted precise location and enabled system location. The platform may deny or reject the scan. Keep the page visible, do not scan during calls; mobile data may briefly be interrupted. Only band 79 confirmation, operator codes and signal summary are retained, never raw identities. No band locks, network selection changes or modem writes. Scan detection is not proof of serving carrier aggregation. A/B captures now retain n79 serving callbacks and best simultaneous n79 configuration, and collect device-wide mobile-interface receive counter deltas regardless of default transport (including VPN). This metric is not specific to the selected SIM or VPN tunnel.

## v1.3.2 scan controls

Run N41 as a positive control, N79 as the target, and NR_ALL as a broader NR request, individually. A completed scan with zero NR records is inconclusive. Preserve reported bands, distinct NR frequency numbers (maximum 128), record counts and separate n79 explicit-band, frequency-only, and conflicting evidence. n41 frequency-only evidence is ambiguous because of overlapping bands. No PCI/NCI or raw cell records are retained; exported frequency/PLMN summaries can reveal coarse network context. Selection-policy readback is optional and read-only; unavailable/empty cannot prove bands are enabled or disabled. No new modem writes or frequency locking are implemented. Full modem UE capability is not exposed by this check.

## v1.3.3 invalid band sentinel fix

Ignore non-positive and unavailable integer band identifiers consistently in classification and reporting. An n79-range ARFCN with no valid band remains a frequency candidate, not a confirmed service channel. Show ARFCNs and candidate frequency/PLMN/signal evidence in the UI and export, bounded to 64 evidence records. Old v1.3.2 conflict reports without detailed evidence are labeled unresolved. No radio configuration is changed.

## v1.3.4 one-tap n79 diagnostic

Runs one directed scan followed by a separate 60-second serving-carrier capture on the same active data subscription. The report retains both phases, serving DL/UL ARFCN and bandwidth, explicit versus frequency-only n79 evidence, device-wide mobile RX/TX counters, and cached NR cell observations every five seconds (not a serving-carrier or fresh measurement guarantee). No traffic is generated, no radio settings are changed, no raw cell IDs or system bug reports are collected. Keep location enabled and use mobile data during monitoring. Full UE Capability/RRC signalling remains unavailable via public Telephony APIs. Export is user-initiated.

## v1.3.5 active cellular demand experiment

Separately initiated by the user; records an initial five-second baseline, then requests the existing validated default cellular network using public ConnectivityManager APIs. With Wi-Fi/VPN off, bounded traffic to Cloudflare's published measurement endpoints (200 MB download, 16 MB generated upload payload, plus overhead) is sent using the ordinary default route. No process binding or routing bypass. Traffic stops on network change, session interruption or time/byte limits; callback released. Serving channel monitoring continues for 60 seconds. Report includes phase timestamps, byte counters, power saver and best-effort adaptive connectivity setting readback. The settings button opens Android settings so the user can change their own preference and restore it afterward. No automatic secure-setting writes or CA/band locks. This tests demand-driven policy only, not a guarantee of CA capability. No production release is published by this change.

## v1.3.6 additive selection-policy experiment

Uses the documented, permission-checked system selection API only if the existing authorized session can resolve both methods and read the original explicit policy. For one idle SIM, add n79 to an existing unrestricted-channel NR band list containing n41, retaining all other bands and RATs. No writes for empty, unreadable, ambiguous, already-allowed or channel-restricted policies. Save a local atomic recovery journal before the attempt. Require positive setter callback and exact policy readback before running the existing active monitor. Restore and verify the original; retain recovery journal on failure and offer explicit recovery for the original SIM. No write if an unrelated current policy is observed. Process death/permission loss can require manual recovery; do not uninstall until recovery is verified. This is not a CA capability change or forced attachment. Source: AOSP Android 17 CTS TelephonyManagerTest and PhoneInterfaceManager; no permission expansion.
