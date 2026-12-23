<div align="center">

# OPPOPods Next

**System-level OPPO earphone control for HyperOS devices**

[![Platform](https://img.shields.io/badge/Platform-Android-green?style=flat-square&logo=android)](https://android.com)
[![LSPosed](https://img.shields.io/badge/Framework-LSPosed-blueviolet?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![HyperOS](https://img.shields.io/badge/ROM-HyperOS%203%2F4-orange?style=flat-square)](https://hyperos.mi.com)


[Download release](https://github.com/yoejian233-byte/OppoPods-Next/releases/latest) · English · [简体中文](README.md)

</div>


An Xposed module that provides system-level OPPO earphone control for Xiaomi HyperOS devices.


### Earphone Features

- **Noise Cancellation Control** — Switch between Off / Noise Cancellation / Adaptive / Transparency modes
- **Game Mode** — Low-latency audio toggle, with support for automatically enabling it when connected
- **Battery Display** — Real-time battery display for the left earbud, right earbud, and charging case

### HyperOS Integration
- **Hyper Island** — Supports the official Hyper Island or the module's built-in Hyper Island
- **Fusion Device Center** — Supports controls in Fusion Device Center
- **Settings Integration** — Supports controls in system Bluetooth settings
- **Device Transfer** — Supports one-tap multi-device transfer in Fusion Device Center
- **Model Spoofing** — Spoofs a supported Xiaomi earphone model

### Module Features
- **Quick Popup** — Tap the notification or Control Center earphone card to open a floating popup with battery, noise cancellation, and game mode controls; tap "More" to enter the full page
- **Quick Launch** — From the notification or Control Center earphone card, quickly jump to HeyMelody, module settings, or system settings
- **Custom Earphone Image** — Import images from an installed copy of HeyMelody, choose your own images, and use locally cached animation

### System Requirements

- Xiaomi, Redmi or POCO running **HyperOS 3 or 4** (Android 15+). System hooks stay inactive on unknown or unsupported systems.
- [Offline compatibility checks](tools/hyperos-compat.md). Open **Diagnostics & feedback** from the home screen to inspect process status, preview a redacted report before choosing to upload, or export the report as JSON.
- **LSPosed** API version >= 101

### Usage

1. Install the APK
2. Enable the module in LSPosed and select the recommended scopes
3. Use the one-tap scope restart button in the top-right corner of the app
4. Connect your OPPO earphones via Bluetooth

### In-place updates

After an update, the app checks running hosts. Hosts running the 2.4.1 or newer upgrade logic also check their own code fingerprint in the new APK on package replacement. Opening the app also schedules a check if the update broadcast was delayed. The compatibility card shows the loaded version and Bluetooth upgrade result.

- UI, codec selection flow and model catalog changes can reuse a compatible Bluetooth process. The app sends settings after identity verification. Hosts refresh model data on the next lookup.
- A changed Bluetooth runtime normally reloads once when idle. This briefly disconnects Bluetooth devices. Checks are deferred during calls or media playback. An unanswered query never forces a restart.
- When migrating from a version such as 2.3.8, the app requests root access for a one-time reload if the legacy Bluetooth host replies. Manual restart remains available if access is denied. Other legacy hosts adopt the new mechanism on their next normal restart. Initial installation still requires enabling the scopes.

### Audio protocol

Open the headset details and choose **Audio protocol**. Available codecs depend on the headset and phone. The selected row reflects the active media route. On supported headsets, the separate Hi-Res switch appears only while LHDC is active. Selecting LHDC leaves Hi-Res off if it was off. Moving to AAC or LC3 with Hi-Res on first requires the headset to confirm that Hi-Res is off.

Selecting LC3 automatically turns off dual device connection and waits for confirmation from the headset. This disconnects the second device. Dual device connection cannot be enabled while LC3 is active. To use two devices again, select a classic codec and then re-enable dual device connection. When you reopen the page on LC3, you can directly choose a classic codec previously reported for this headset on this phone. The app checks support again when switching back. A2DP appears as a fallback only when no usable codec list is available. Open **Advanced parameters** for sample rate, bit depth, channels and other audio settings.

### OPPO LE Audio (LC3)

Open **Settings → OPPO LE Audio**. The master switch is followed by latency, connection, stability and vendor-protocol settings.

The master switch defaults to off. Device selection, all advanced options, parameter editing and reset are disabled until it is enabled. Existing saved master-switch values are preserved.

Use **Select target devices** below the master switch to select paired earbuds and save a MAC whitelist. Cancel leaves it unchanged. The list starts empty. Selecting LC3 in Audio Protocol temporarily adds the current headset and waits for Bluetooth to confirm the selection. Switching back removes automatic entries and preserves manual selections. Device names are no longer used; classic and LE members are associated only through system address/group mappings. Removing a target releases its module GATT holders. Restoring advanced defaults preserves target selection.

AT replies alone are insufficient: preserve/repair classic A2DP and HFP policy first, establish the lead earbud HFP initialization channel, give LE Audio a connection opportunity, complete the group, retain both GATT links and activate the lead. Enabling only system LC3 may disable classic/HFP and prevent AT initialization. Java CONNECTED alone does not guarantee stable audio on both earbuds.

Connection-policy repair, LE priority, direct LE initiation, startup classic reconnection, GATT retention, group completion, context repair and vendor initialization default to enabled. **HFP gating defaults to off and should remain off** for Enco X3 earbud coordination. **Global low latency defaults to off** because bitrate and quality may decrease and the system may reset game state during playback. Context repair never overwrites a nonzero system value. GATT holders may increase power usage and are released on manual disconnect, ACL loss or feature disable.

User-disabled profiles are tracked in the current Bluetooth process; inherited disabled policies from a previous process cannot be reliably distinguished and may be repaired. Startup classic reconnection is limited to one attempt per startup cycle and is not triggered by LE disconnection after closing the case. Missing group members receive one direct completion attempt per manual connection intent; an initial service-discovery failure with ACL still online may trigger one GATT cache refresh and retry.

Restart the Bluetooth process to load new hook code on first installation or when that code changes. Once the Bluetooth process has loaded the list sync logic from 2.3.7 or later, you can switch LC3 after a compatible app upgrade without restarting Bluetooth. Newer selections take precedence over stale preference callbacks. Basic `OppoPods-LEAudio` logs now include hook installation, policy repair, AT traffic, LE state, group completion and GATT holder lifecycle. Defaults: Vendor ID `1946`, OESF mask `0x3f`.

This port restores the connection/stability path, but does not yet include the reference module BLE/SIRK cross-phone ownership protocol or automatic group yielding on HCI 0x13. Manual disconnect pauses local group reconnection and releases holders; a new manual connection resumes it.

### Upstream and credits

OPPOPods Next is a community-maintained derivative based on [OppoPods-Enhanced v2.3.1](https://github.com/1812z/OppoPods/tree/a0bd667a404e3a6254211bdc8db12901eb6345b3).

| Project | Role |
| --- | --- |
| [OppoPods-Enhanced](https://github.com/1812z/OppoPods) · 1812z | Direct upstream for HyperOS integration and earbud controls |
| [HyperPods](https://github.com/Art-Chen/HyperPods) · Art-Chen | Original Xposed project |
| [OPPOPods](https://github.com/Leaf-lsgtky/OppoPods) · Leaf-lsgtky | Upstream OPPO earbud adaptation |
| [OPPOLeaConnect](https://github.com/Leaf-lsgtky/OPPOLeaConnect) · Leaf-lsgtky | Reference for LE Audio connections, policy repair and earbud stability |
| [Miuix](https://github.com/YuKongA/miuix) · YuKongA | Compose UI component library |
| HyperIsland · 1812z | Reference for liquid glass and appearance components |
| [PairFree](https://github.com/Omega-Destroyer/PairFree) and [QuickBuds](https://github.com/MageshwarSV/QuickBuds) | Public interoperability references for seven realme models |

### License

[GNU General Public License v3.0](LICENSE). Copyright remains with the respective upstream projects and contributors.
