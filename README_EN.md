<div align="center">

# OPPOPods Next

**Check battery levels on opening the case and control your earbuds from Xiaomi Control Center**

[![HyperOS 3 / 4](https://img.shields.io/badge/HyperOS-3%20%2F%204-ff6900?style=flat-square)](docs/hyperos.md)
![Android 15+ ARM64](https://img.shields.io/badge/Android-15%2B%20%C2%B7%20ARM64-257650?style=flat-square&logo=android&logoColor=white)
[![LSPosed API 101+](https://img.shields.io/badge/LSPosed-API%20101%2B-6745ad?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![GPL v3](https://img.shields.io/badge/License-GPLv3-3966ae?style=flat-square)](LICENSE)

**[Download v2.4.3 APK](https://github.com/yoejian233-byte/OppoPods-Next/releases/download/v2.4.3/OppoPods-2.4.3-release.apk)**　·　[Latest release](https://github.com/yoejian233-byte/OppoPods-Next/releases/latest)　·　[SHA-256](https://github.com/yoejian233-byte/OppoPods-Next/releases/download/v2.4.3/SHA256SUMS.txt)　·　[简体中文](README.md)

[Device catalog](docs/devices.md)　·　[HyperOS compatibility](docs/hyperos.md)　·　[Report an issue](https://github.com/yoejian233-byte/OppoPods-Next/issues/new)

</div>

OPPOPods Next is an open-source Xposed module for Xiaomi HyperOS. Connect your OPPO earbuds to switch noise control or game mode on the system card. Tap **More settings** to adjust EQ, change gestures, select a codec or manage connections to your phone and PC.

<div align="center">
  <img src="docs/releases/2.4.3/enco-x3-controls.jpg" width="38%" alt="Enco X3 Control Center card with transparency and voice enhancement enabled">
  <img src="docs/releases/2.4.3/enco-x3-equalizer.jpg" width="38%" alt="Six-band custom EQ for the Enco X3">
  <br>
  <sub>Xiaomi 15 × OPPO Enco X3 · Control Center and six-band EQ · Screenshots from a 2.4.3 test build</sub>
</div>

## Check your devices

- **Phone**　Xiaomi, Redmi or POCO running HyperOS 3 or 4 on Android 15 or newer, ARM64. Set up LSPosed with Xposed API 101 support first. System hooks stay inactive on unrecognized or out-of-scope systems.
- **Earbuds**　Our main hardware tests used the OPPO Enco X3 and Enco Clip2. Look up OnePlus, realme and other models by name or product ID in the [device catalog](docs/devices.md). Controls vary with region, firmware and the capabilities reported by the earbuds.
- **System components**　Xiaomi Bluetooth and MiLink can update independently. Some older builds use a fallback pop-up or a compact card. See [HyperOS builds](docs/hyperos.md).

## Install and update

1. Install the signed APK above. In LSPosed, enable **OPPOPods Next** and select all four recommended scopes.
2. Open the app and allow Nearby devices access when prompted. On first use, open **Diagnostics and feedback → Debug tools → Restart Scope** and grant root access when prompted. Finish calls and playback first. Restarting Bluetooth briefly disconnects all Bluetooth devices.
3. Pair or connect the earbuds in system Bluetooth settings. Open their card in Control Center and tap **More settings** for device details. **Diagnostics and feedback** on the home page shows which running processes have loaded the module.

<details>
<summary>What each scope does and how in-place upgrades work</summary>

| Recommended scope | Role |
| --- | --- |
| Bluetooth `com.android.bluetooth` | Connections, battery reporting, status bar, A2DP settings and LE Audio |
| Xiaomi Bluetooth `com.xiaomi.bluetooth` | Native pop-ups, battery levels and connection alerts |
| MiLink `com.milink.service` | Control Center cards, artwork and settings shortcuts |
| Settings `com.android.settings` | HD audio / LHDC entry and version selection in Bluetooth settings |

An in-place update requires a matching signature. If the old app uses another certificate, back up any data you need before uninstalling it and installing this release.

After an update, the app checks running hosts. Hosts running the 2.4.1 or newer upgrade logic also check their own code fingerprint in the new APK on package replacement. Opening the app also schedules a check if the update broadcast was delayed. The compatibility card shows the loaded version and Bluetooth upgrade result.

- UI, codec selection flow and model catalog changes can reuse a compatible Bluetooth process. The app sends settings after identity verification. Hosts refresh model data on the next lookup.
- A changed Bluetooth runtime normally reloads once when idle. This briefly disconnects Bluetooth devices. Checks are deferred during calls or media playback. An unanswered query never forces a restart.
- When migrating from a version such as 2.3.8, the app requests root access for a one-time reload if the legacy Bluetooth host replies. Manual restart remains available if access is denied. Other legacy hosts adopt the new mechanism on their next normal restart. Initial installation still requires enabling the scopes.

</details>

## Everyday controls

| Task | Available options |
| --- | --- |
| Check the batteries | See left, right and case levels. Choose Xiaomi’s native pop-up or the module’s 3D view. Limit pop-ups to the home screen or hide them in landscape. |
| Change modes | Use the Control Center card for noise cancellation, transparency, game mode or spatial sound. Depending on the model, adjust ANC strength, enhance voices, enable adaptive noise control or use head tracking. |
| Tune the sound | Choose a Master Tuning preset or edit, save and delete custom EQ curves. Some models offer bass enhancement, a personal listening profile, an ear tip fit test and personalized ANC. |
| Assign gestures | Set playback, track, assistant and call actions separately for each side. Choose which modes to cycle through on a long press. |
| Use wear detection | Pause and resume playback on removal and insertion. Optional output switching sends media to the phone speaker when both buds are out. Some models support Find earbuds, a remote shutter (requires root) and conversation detection. |
| Share earbuds between phone and PC | Open **Connected devices** to see hosts. Some models support priority selection, connection, disconnection or unpairing. When two headsets are connected to the phone, each card opens its own settings. |
| Customize alerts and appearance | The system Super Island appears on connection. The module also lets you choose insertion, removal and in-case events. Configure status bar icons, automatic game mode, device identity emulation, themes, wallpaper and blur. |
| Manage artwork and companion apps | Import local HeyMelody images with root, select your own artwork or reuse local models and animations. Hand control to HeyMelody or realme Link for companion features. Use the official app for firmware updates. |

<details>
<summary>Preview case animations · 24 product IDs and 57 model and color combinations</summary>

[![Animated OPPO Enco and OnePlus case artwork](docs/releases/2.4.3/oppopods-earbud-animation-grid.gif)](docs/releases/2.4.3/oppopods-earbud-animation-grid.gif)

This gallery uses existing local animation frames. What you see depends on your device, color and local files. The full collection is not bundled with the APK.

</details>

## Choosing an audio codec

Open **Earphones → device details → Audio protocol**. The check mark follows the active media output. The phone and earbuds determine available codecs. **Advanced parameters** contains sample rate, bit depth, channel mode and LHDC quality where available.

| Goal | Steps |
| --- | --- |
| Use a phone and PC together | Choose an available classic Bluetooth codec such as SBC, AAC or LHDC. After leaving LC3, enable dual-device connection again manually. |
| Enable Hi-Res | Select LHDC first. The separate Hi-Res switch appears on supported models once LHDC is active. Before switching to AAC or LC3 the module asks the earbuds to turn off active Hi-Res and waits for confirmation. |
| Enable spatial audio | On models where spatial audio and Hi-Res are mutually exclusive, confirm the change in the app. The earbuds may briefly reconnect. |
| Try LE Audio | Select LC3. The app temporarily adds the current device to the target list. Returning to classic audio removes automatic entries and preserves manual selections. |

> [!IMPORTANT]
> **Selecting LC3 turns off dual-device connection and disconnects the second host.** The module waits for confirmation and keeps multipoint disabled while using LC3. This is a project policy. To switch back, choose a previously confirmed classic codec or use A2DP if the list is unavailable.

<details>
<summary>Advanced OPPO LE Audio settings, defaults and limitations</summary>

Open **Settings → OPPO LE Audio**. The master switch is followed by latency, connection, stability and vendor-protocol settings.

The master switch defaults to off. Device selection, all advanced options, parameter editing and reset are disabled until it is enabled. Existing saved master-switch values are preserved.

Use **Select target devices** below the master switch to select paired earbuds and save a MAC whitelist. Cancel leaves it unchanged. The list starts empty. Selecting LC3 in Audio Protocol temporarily adds the current headset and waits for Bluetooth to confirm the selection. Switching back removes automatic entries and preserves manual selections. Device names are no longer used. Classic and LE members are associated only through system address/group mappings. Removing a target releases its module GATT holders. Restoring advanced defaults preserves target selection.

The module first repairs classic A2DP and HFP policy, establishes the lead earbud HFP initialization channel, attempts an LE Audio connection, completes the group, retains both GATT links and activates the lead earbud. Enabling only system LC3 may disable classic/HFP and prevent AT initialization. Java CONNECTED alone does not guarantee stable audio on both earbuds.

Connection-policy repair, LE priority, direct LE initiation, startup classic reconnection, GATT retention, group completion, context repair and vendor initialization default to enabled. **HFP gating defaults to off and should remain off** for Enco X3 earbud coordination. **Global low latency defaults to off** because bitrate and quality may decrease and the system may reset game state during playback. Context repair never overwrites a nonzero system value. GATT holders may increase power usage and are released on manual disconnect, ACL loss or feature disable.

User-disabled profiles are tracked in the current Bluetooth process. Inherited disabled policies from a previous process cannot be reliably distinguished and may be repaired. Startup classic reconnection is limited to one attempt per startup cycle and is not triggered by LE disconnection after closing the case. Missing group members receive one direct completion attempt per manual connection intent. An initial service-discovery failure with ACL still online may trigger one GATT cache refresh and retry.

Restart the Bluetooth process to load new hook code on first installation or when that code changes. Once the Bluetooth process has loaded the list sync logic from 2.3.7 or later, you can switch LC3 after a compatible app upgrade without restarting Bluetooth. Newer selections take precedence over stale preference callbacks. Basic `OppoPods-LEAudio` logs now include hook installation, policy repair, AT traffic, LE state, group completion and GATT holder lifecycle. The default values are Vendor ID `1946`, OESF mask `0x3f`.

This port restores the connection/stability path, but does not yet include the reference module BLE/SIRK cross-phone ownership protocol or automatic group yielding on HCI 0x13. Manual disconnect pauses local group reconnection and releases holders. Connecting manually resumes it.

</details>

## What Next adds to the upstream project

Development started from [1812z/OppoPods v2.3.1](https://github.com/1812z/OppoPods/tree/a0bd667a404e3a6254211bdc8db12901eb6345b3).

- **Case events and reconnection** — Cancel pending pop-ups when the case closes and track newly opened windows separately. Pause reconnection with both buds in the case and keep the link when one is out. Handle audio quality restarts separately to reduce duplicate pop-ups.
- **Control Center** — Keep Xiaomi’s icons in the outer view and device list. Show model artwork in details and pin it with the title and battery levels while controls scroll. Game mode follows earbud feedback. Switching headsets opens the correct page at the top.
- **Model-specific features** — Filter ANC levels, spatial sound, EQ and gestures by product ID, reported capabilities and firmware. Seven realme profiles add direct controls including volume boost, dynamic effects, wind reduction and long-press mode selection where supported. Hardware confirmation is pending.
- **Audio and connectivity** — Coordinate codec changes with Hi-Res and multipoint. Handle Bluetooth interface differences, vendor initialization, both LE Audio members and manual disconnects.
- **Background work and updates** — Reduce background queries, duplicate logs and redundant card updates. Reduce scan intensity after a pop-up appears. Check host versions individually to preserve compatible connections. The effect on whole-phone battery life remains unquantified.
- **Diagnostics and regression tests** — Inspect loaded versions, preview redacted reports, simulate firmware conditions and replay protocol traces to check responses and isolation between headsets.

## Verification

| Scope | Evidence |
| --- | --- |
| Xiaomi 15 × Enco X3 | Earlier builds covered case events, Control Center, game mode, six-band EQ, spatial audio, codec switching and feedback. LC3 connection and codec state were checked. Stereo playback, calls and cold starts still need testing on LC3. |
| Xiaomi 15 × Enco Clip2 | Earlier builds covered repeated opening and closing, one earbud outside a closed case, phone and PC playback, and switching headsets. The card offers immersive sound and off, with head tracking hidden. |
| [Virtual devices and replay](tools/virtual-earbuds.md) | 141 product IDs, 520 simulated firmware conditions and 11,833 requests. 118 IDs declare SPP and 23 do not. The 735 recorded frames come from the X3 and Clip2. |
| [Offline HyperOS checks](tools/hyperos-compat.md) | Ten HyperOS 3 and ten HyperOS 4 builds, including Dimensity devices. Fourteen matched all selected interfaces. Six have pop-up or card limitations. |
| [v2.4.3 build 34](https://github.com/yoejian233-byte/OppoPods-Next/releases/tag/v2.4.3) | 357 tests passed in each of Debug and Release. Release Lint, R8 and signing checks passed. This build was verified on the build machine. Hardware results above come from earlier builds. |

## Troubleshooting and feedback

**Audio works but card controls are missing**

Check that the earbuds are the current media output. After using a companion app, turn off **Yield link to HeyMelody** or **Pause module control**. Inactive devices and some MiLink builds get a compact card. Try **More settings**.

**The pop-up is missing or stays visible**

Check **Settings → Popup**, display permissions, home-screen restrictions and landscape preferences. Run the compatibility check in **Diagnostics and feedback**. A stopped process or older module may give no response. Rapid case events after a long idle period can leave a stale pop-up. Let the connection settle, then close and reopen the case.

**Report an issue**

In **Diagnostics and feedback**, preview the system summary and recent redacted errors. The report excludes raw system logs, Bluetooth addresses and custom device names. Export JSON locally or confirm an upload and copy the feedback number. [Open an issue](https://github.com/yoejian233-byte/OppoPods-Next/issues/new) with the phone, full OS build, earbud model and firmware, app version, steps, expected result and actual result. Include the feedback number if available. Hide Bluetooth addresses, accounts and notifications in public screenshots.

## Build and test

The Gradle daemon requests Oracle JDK 25. Set up Android SDK 37.2 and Python 3.10+. Run these commands from the repository root. Use `gradlew.bat` on Windows.

```sh
./gradlew :app:testDebugUnitTest :melody-core:testDebugUnitTest :app:assembleDebug
python tools/virtual_earbuds.py --native
python tools/hyperos_compat.py
```

[Release build and signing](tools/release.md) · [Protocol recording](tools/earbud_capture/README.md) · [Feedback service](tools/feedback-worker/README.md)

## Upstream and credits

| Project | Role |
| --- | --- |
| [OppoPods-Enhanced](https://github.com/1812z/OppoPods) · 1812z | Direct upstream for HyperOS integration and earbud controls |
| [HyperPods](https://github.com/Art-Chen/HyperPods) · Art-Chen | Original Xposed project |
| [OPPOPods](https://github.com/Leaf-lsgtky/OppoPods) · Leaf-lsgtky | Upstream OPPO earbud adaptation |
| [OPPOLeaConnect](https://github.com/Leaf-lsgtky/OPPOLeaConnect) · Leaf-lsgtky | Reference for LE Audio connections, policy repair and earbud stability |
| [Miuix](https://github.com/YuKongA/miuix) · YuKongA | Compose UI component library |
| HyperIsland · 1812z | Reference for liquid glass and appearance components |
| [PairFree](https://github.com/Omega-Destroyer/PairFree) and [QuickBuds](https://github.com/MageshwarSV/QuickBuds) | Public interoperability references for seven realme models |

## License

[GNU General Public License v3.0](LICENSE). Copyright remains with the respective upstream projects and contributors.
