"""Offline HyperOS 3/4 component checker. Reads definitions, never executes APK code."""
import argparse
from hashlib import sha256
from html import escape
from io import BytesIO
import json
from pathlib import Path
import re
import tempfile
from struct import unpack_from
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
BT = "com.android.bluetooth"
MI = "com.xiaomi.bluetooth"
LINK = "com.milink.service"
SET = "com.android.settings"
PACKAGES = (BT, MI, LINK, SET)


def definitions(data, wanted):
    """Read class_data_item, excluding external references in method_ids/field_ids."""
    if not data.startswith(b"dex\n") or data[4:7] > b"040":
        raise ValueError("Unsupported DEX format")
    def ints(pos, fmt="I"):
        return unpack_from("<" + fmt, data, pos)
    def varint(pos):
        value = 0
        for shift in range(0, 35, 7):
            b = data[pos]
            pos += 1
            value |= (b & 127) << shift
            if b < 128:
                return value, pos
        raise ValueError("Invalid DEX integer")
    _, strings, nt, types, _, protos, _, fields, _, methods, nc, classes = ints(56, "12I")
    def string(index):
        _, start = varint(ints(strings + 4 * index)[0])
        return data[start:data.index(0, start)].decode("utf-8", errors="replace")
    names = [string(ints(types + 4 * i)[0]) for i in range(nt)]
    for i in range(nc):
        cls, _, parent, _, _, _, pos, _ = ints(classes + 32*i, "8I")
        name = names[cls][1:-1].replace("/", ".")
        if not wanted(name):
            continue
        members = []
        if pos:
            counts = []
            for _ in range(4):
                count, pos = varint(pos)
                counts.append(count)
            for kind, count in enumerate(counts):
                index = 0
                for _ in range(count):
                    delta, pos = varint(pos)
                    index += delta
                    flags, pos = varint(pos)
                    table = fields if kind < 2 else methods
                    owner, idx, key = ints(table + index * 8, "HHI")
                    if owner != cls:
                        raise ValueError("DEX owner mismatch")
                    if kind < 2:
                        descriptor = ":" + names[idx]
                    else:
                        _, pos = varint(pos)
                        _, ret, args = ints(protos + idx*12, "III")
                        params = ints(args+4, str(ints(args)[0]) + "H") if args else ()
                        descriptor = "(" + "".join(names[p] for p in params) + ")" + names[ret]
                    members.append(("static " if flags & 8 else "") + string(key) + descriptor)
        yield name, (names[parent][1:-1].replace("/", ".") if parent < nt else None, members)


def inspect_apk(path, wanted):
    found = {}
    def read_archive(z, nested=False):
        for n in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", n):
                for name, item in definitions(z.read(n), wanted):
                    if name in found and found[name] != item:
                        raise ValueError("Ambiguous class " + name)
                    found[name] = item
            elif not nested and re.fullmatch(r"assets/qigsaw/preloadedFeature[^/]*\.zip", n):
                with ZipFile(BytesIO(z.read(n))) as plugin:
                    read_archive(plugin, True)
    with ZipFile(path) as z:
        read_archive(z)
    return found

D = "Landroid/bluetooth/BluetoothDevice;"
S = "Ljava/lang/String;"
A = BT + ".btservice.AdapterService"
P = BT + ".ble.app"
FC = P + ".fastconnect"
CTRL = FC + ".airpods.MiuiAirPodsFastConnectController"
RES = FC + ".MiuiFastConnectResource"
MX = "com.xiaomi.mxbluetoothsdk."
BLE = "com.miui.circulate.world.sticker.blecard.BleView"
DETAIL = "com.miui.circulateplus.world.headset.HeadSetsDetail"
HOST = "com.milink.util.MaterialUtils"
PROFILE = "onProfileServiceStateChanged(Lcom/android/bluetooth/"
BIND = "(Lcom/miui/circulate/api/service/CirculateDeviceInfo;" + S*2 + "ZLcom/miui/circulate/world/base/"
OLD_BIND = BIND + "g;Lcom/miui/circulate/world/ringfind/RingFindDeviceManager;)V"
NEW_BIND = BIND + "h;Lrf/g;)V"
GLOBAL_BIND = OLD_BIND.replace("/base/g;", "/base/h;")
LITE_BIND = OLD_BIND.replace("com/miui/circulate/world/base/g;", "M4/e;")
CARD = "com.miui.circulate.world.sticker.BluetoothCardView"
INFO = "com.miui.circulate.api.service.CirculateDeviceInfo"
REMOTE = BT + ".btservice.RemoteDevices"
VC = BT + ".vc.VolumeControlService"
CALLBACK = "Lcom/android/bluetooth/ble/app/IFastConnectClientCallBack;"
# Each entry is a complete definition (including staticness and return type).
# | denotes alternatives for the same semantic operation.
RULES = {
    "连接": (BT, {
        A: ["onCreate()V", f"setBatteryLevel({D}IZ)V", f"getIdentityAddress({S}){S}"],
        BT+".a2dp.A2dpService": [f"handleConnectionStateChanged({D}II)V", "mHandler:Landroid/os/Handler;"],
    }),
    "A2DP": (BT, {BT+".a2dp.A2dpService": [
        f"setActiveDevice({D})Z", f"setConnectionPolicy({D}I)Z",
        f"codecConfigUpdated({D}Landroid/bluetooth/BluetoothCodecStatus;Z)V",
        f"setCodecConfigPreference({D}Landroid/bluetooth/BluetoothCodecConfig;)V"
        f"|setCodecConfigPreference({D}[Landroid/bluetooth/BluetoothCodecConfig;)V",
    ]}),
    "LE Audio": (BT, {
        A: [PROFILE+"btservice/ProfileService;I)V|"+PROFILE+"profile/ProfileService;I)V"],
        BT+".hfp.HeadsetNativeInterface": [f"atResponseCode({D}II)Z", f"atResponseString({D}{S})Z"],
        BT+".hfp.HeadsetStateMachine": [f"processUnknownAt({S}{D})V"],
        BT+".vc.VolumeControlService": [f"connectionStateChanged({D}II)V"],
        BT+".le_audio.LeAudioService": [f"connect({D})Z", f"setActiveDevice({D})Z",
                                        f"getGroupId({D})I", f"setConnectionPolicy({D}I)Z"],
    }),
    "LE 回调": (BT, {
        A: [f"connectAllEnabledProfiles({D})I", f"disconnectAllEnabledProfiles({D}I)I|disconnectAllEnabledProfiles({D})I",
            f"findBrDevice({S}){D}", f"findLeAudioDevices({S})Ljava/util/List;"],
        REMOTE: ["aclStateChangeCallback(I[BIIIII)V|aclStateChangeCallback(I[BIIII)V", f"getDevice([B){D}"],
        VC: [f"handleVolumeControlChanged({D}IIIZZ)V|handleVolumeControlChanged({D}IIZZ)V"],
        BT+".le_audio.LeAudioService": [f"deviceConnected({D})V", f"deviceDisconnected({D}Z)V"],
        BT+".vc.VolumeControlNativeInterface": ["setGroupVolume(II)V", "muteGroup(I)V", "unmuteGroup(I)V"],
        BT+".btservice.PhonePolicy": ["autoConnect()V", f"autoConnectLeAudio({D})V"],
    }),
    "小米蓝牙": (MI, {
        BT+".ble.MiuiApplication": ["onCreate()V"],
        MI+".qigsaw.reporter.SampleSplitLoadReporter": [f"onLoadOK({S}Ljava/util/List;J)V"],
        P+".headset.BluetoothHeadsetService": ["onBind(Landroid/content/Intent;)Landroid/os/IBinder;"],
    }),
    "原生弹窗": (MI, {
        P+".IFastConnectService": [f"getDeviceConnectStateForAirPods({S})I", "notifyActivityIsFrontForAirPods(Z)V",
                                  f"registerForAirPods({CALLBACK})V", f"unregisterForAirPods({CALLBACK})V"],
        P+".IFastConnectClientCallBack": [f"closeDialogForAirPods({S})V", f"deviceBatteryStateUpdate({S}ZIIII)V"],
        FC+".airpods.AirPodsInfo": [f"static buildPodsStatus({S})Lcom/android/bluetooth/ble/app/fastconnect/airpods/AirPodsInfo;"],
        FC+".airpods.HomeScreenChecker": ["static isOnHomeOrCoverScreen(Landroid/content/Context;)Z|static isOnHomeScreen(Landroid/content/Context;)Z"],
        FC+".MiuiFastConnectActivity": ["mPairingAlert:Lmiuix/appcompat/app/PairingDialog;"],
        "@id": ["imageViewBoxLayout", "textViewBoxBattery", "textViewHeadsetBatterySingle", "textViewHeadsetBattery"],
        FC+".Constants": ["static ENABLE_DYNAMIC_RESOURCE:Z"],
        CTRL: ["onActivityCreate()V", "onActivityDestroy()V", "setConnectDeviceDialog(I)V", "goToSuitableDialog(I)V",
               f"getAirPodsState({S})[{S}", f"loadDynamicPicture({S})Z", "initParameter()Z",
               "setConnectSuccessLayout(Landroid/view/View;)Z", "setConnectSuccessLayoutDetail(Landroid/view/View;)V",
               "mFastConnectClientCallBack:"+CALLBACK, "mFastConnectServiceConnection:Landroid/content/ServiceConnection;",
               "mActivityContext:Lcom/android/bluetooth/ble/app/fastconnect/MiuiFastConnectActivity;",
               "mAirPodsInfo:Lcom/android/bluetooth/ble/app/fastconnect/airpods/AirPodsInfo;",
               "mHeadsetIconDrawable:[Landroid/graphics/drawable/Drawable;", "mHeadsetBoxIconDrawable:Landroid/graphics/drawable/Drawable;",
               "mLocalResource:Lcom/android/bluetooth/ble/app/fastconnect/MiuiFastConnectResource;",
               "mCloudResRecord:Lcom/android/bluetooth/ble/app/fastconnect/MiuiCloudResRecord;",
               "mView:Landroid/view/View;", "mCanRunSuccessAnimation:Z", "mHasRunSuccessAnimation:Z"],
        RES: [f"initParameter({S}{S}ZIIIIIIIIIIZZ)V", "setAlphaAnimationState(ILandroid/view/ViewGroup;)V",
              "mIsExsitTwoAnimation:Z", "mAlphaAnimationState:I"],
        FC+".MiuiCloudResRecord": ["mLayout:I", "mTwsHeadset:Z", "mAllowSync:Z", "mDeviceName:"+S,
                                    "mRecordDocument:Lorg/w3c/dom/Document;"],
    }),
    "耳机控制": (LINK, {
        **{MX+owner: [f"{name}({D})I" for name in (
            "checkIsMiTWS", "getBatteryLevel", "getAncState", "getDeviceRunInfo", "openAnc", "closeAnc", "openTransparent"
        )] + [f"getDeviceId({D}){S}", f"getWearStatus({D}){S}", f"isLeAudio({D})Z", f"isMiTWS({S})Z",
              f"isSupportAudioSwitch({S})I", f"switchToHeadsetActivity({D})V"]
           for owner in ("manager.MxBluetoothManager", "service.MxBluetoothService")},
        "com.miui.headset.runtime.AncBatteryModel": ["getDeviceSpatialType()I", "setDeviceSpatialType(I)V"],
        "com.miui.headset.runtime.ProfileContext": [f"getAudioSpatialEffectState({D})I", f"switchToHeadsetActivity({D})V"],
        "com.miui.headset.runtime.AncBatteryController": [f"setFindRing({D}I)I"],
    }),
    "详情布局": (LINK, {
        BLE: ["onAttachedToWindow()V", "b"+OLD_BIND+"|e"+OLD_BIND+"|h"+NEW_BIND+"|e"+GLOBAL_BIND+"|d"+LITE_BIND],
        "@id": ["headsets_control", "device_item", "mi_audio_ring_card"],
    }),
    "设置 LHDC": (SET, {
        "com.android.settingslib.bluetooth.CachedBluetoothDevice": [f"isSupportedCodec({S}{S})Z"],
        SET+".bluetooth.DeviceProfilesSettings": ["getCodecConfig(Landroid/bluetooth/BluetoothA2dp;II)Landroid/bluetooth/BluetoothCodecConfig;"],
    }),
}
LITE = {CARD: ["d"+LITE_BIND], INFO: ["devicesType:"+S],
        "@id": ["device_card", "circulate_bluetooth_card_more_setting",
                "circulate_bluetooth_card_title", "circulate_bluetooth_card_iamge"]}
LITE_GLOBAL = {CARD: ["e"+OLD_BIND], INFO: ["devicesType:"+S],
               "@id": ["device_card", "circulate_bluetooth_card_more_setting",
                       "circulate_bluetooth_card_title", "circulate_bluetooth_card_image"]}
GENERIC_ROWS = {"audio_ring_card", "audio_ringing_view", "audio_effect_card", "audio_effect_view"}
MODERN = {HOST: ["static b(Landroid/view/View;)V"],
          "@id": ["anc_select_card", "headset_device_name", "mi_audio_effect_select_card", "limited_scroll_view"]}
LEGACY = {DETAIL: ["onAttachedToWindow()V", "setHeadsetDeviceInfo(Lcom/miui/circulate/api/protocol/headset/HeadsetDeviceInfo;)V"],
          "@id": ["headset_title", "circulate_headset_icon", "battery_card", "anc_card", "anc_noise_cancel", "anc_off", "spatial_head_tracking"]}


def popup_ids(path, aapt):
    import subprocess
    ids = set()
    def add(apk):
        raw = subprocess.check_output([aapt, "dump", "resources", apk]).decode("utf8", errors="replace")
        ids.update(re.findall(r"\bresource 0x[0-9a-f]+ id/(\w+)", raw))
    add(path)
    with ZipFile(path) as z, tempfile.TemporaryDirectory() as tmp:
        for name in z.namelist():
            if re.fullmatch(r"assets/qigsaw/preloadedFeature[^/]*\.zip", name):
                plugin = Path(tmp)/"plugin.apk"
                plugin.write_bytes(z.read(name))
                add(plugin)
    return sorted(ids)


def scan(directory, aapt):
    import subprocess
    data = {}
    for pkg in PACKAGES:
        path = directory / (pkg+".apk")
        if not path.is_file():
            continue
        owners = {owner for package, rules in RULES.values() if pkg == package for owner in rules}
        if pkg == LINK:
            owners.update([HOST, DETAIL, CARD, INFO])
        classes = inspect_apk(path, lambda n: n in owners or (pkg == MI and n.startswith(FC+".")))
        def dump(mode):
            return subprocess.check_output([aapt, "dump", mode, path]).decode("utf8", errors="replace")
        info = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", dump("badging"))
        if not info or info[1] != pkg:
            raise ValueError(f"Wrong package for {path}")
        if pkg == MI:
            classes["@id"] = (None, popup_ids(path, aapt))
        if pkg == LINK:
            ids = re.findall(r"\bresource 0x[0-9a-f]+ id/(\w+)", dump("resources"))
            if not ids:
                raise ValueError("No resource table for MiLink")
            classes["@id"] = (None, ids)
        data[pkg] = {"version": info[3], "code": info[2], "sha256": sha256(path.read_bytes()).hexdigest(),
                     "classes": classes}
    return data

def evaluate(data):
    results = {}
    link = data.get(LINK, {}).get("classes", {})
    ids = set(link.get("@id", (None, []))[1])
    lite = None
    if DETAIL not in link and HOST not in link and "headsets_control" not in ids:
        for layout in (LITE, LITE_GLOBAL):
            if all(set(specs) <= set(link.get(owner, (None, []))[1]) for owner, specs in layout.items()):
                lite = layout
                break
    for feature, (pkg, rules) in RULES.items():
        classes = data.get(pkg, {}).get("classes", {})
        checks = []
        def check(owner, options):
            cursor, seen = owner, set()
            while cursor in classes and cursor not in seen:
                seen.add(cursor)
                parent, members = classes[cursor]
                hits = [x for x in options.split("|") if x in members]
                if hits:
                    return (cursor + " " + hits[0], True)
                if not owner.startswith(FC+"."):
                    break
                cursor = parent
            return (owner+" "+options, False)
        for owner, specs in rules.items():
            checks.extend(check(owner, spec) for spec in specs)
        route = ""
        if feature == "详情布局":
            modern = check(HOST, MODERN[HOST][0])[1]
            route = "MaterialUtils" if modern else "HeadSetsDetail"
            if lite:
                route = "BluetoothCardView"
            layout = lite or (MODERN if modern else LEGACY)
            if not lite and not modern and "mi_audio_ring_card" not in ids and ids & GENERIC_ROWS:
                checks.extend(check("@id", name) for name in sorted(GENERIC_ROWS))
            for owner, specs in layout.items():
                checks.extend(check(owner, spec) for spec in specs)
        missing = [label for label, ok in checks if not ok]
        status = "未匹配" if missing else "匹配"
        if pkg not in data:
            status = "无样本"
        elif feature == "原生弹窗" and P+".IFastConnectService" in classes and not checks[0][1]:
            status = "模块回退"
        elif feature == "耳机控制" and missing and all(
            (lite and label == f"com.miui.headset.runtime.ProfileContext switchToHeadsetActivity({D})V")
            or any(marker in label for marker in (" getDeviceRunInfo(", " getDeviceSpatialType(", " setDeviceSpatialType(",
                " getAudioSpatialEffectState(", " setFindRing(")) for label in missing
        ):
            status = "部分接口"
        elif feature == "详情布局" and lite and set(missing) == {"@id headsets_control", "@id mi_audio_ring_card"}:
            status = "精简卡片"
        elif feature == "详情布局" and not lite and not modern and missing and set(missing) == {
            BLE+" onAttachedToWindow()V", "@id mi_audio_ring_card", "@id spatial_head_tracking"
        } and not ids.intersection(GENERIC_ROWS | {"mi_audio_effect_card"}):
            status = "旧版控件"
        elif feature == "详情布局" and not lite and not modern and set(missing) == {
            "@id mi_audio_ring_card", "@id spatial_head_tracking"
        } and GENERIC_ROWS <= ids and "mi_audio_effect_card" not in ids:
            status = "旧版控件"
        results[feature] = {"status": status, "route": route, "missing": missing,
                            "matched": [label for label, ok in checks if ok]}
    return results

BASELINE = Path(__file__).with_name("hyperos-samples.json")


def snapshot(data):
    """Keep only selected declarations, their actual owners and inheritance paths, without bytecode."""
    compact = {}
    for pkg, info in data.items():
        wanted = {owner for target, rules in RULES.values() if pkg == target for owner in rules}
        specs = [spec for target, rules in RULES.values() if target == pkg
                 for values in rules.values() for spec in values]
        if pkg == LINK:
            wanted.update([DETAIL, HOST, CARD, INFO])
            specs.extend(spec for rules in (MODERN, LEGACY, LITE, LITE_GLOBAL) for values in rules.values() for spec in values)
            specs.extend(GENERIC_ROWS | {"mi_audio_effect_card"})
        lookup = {option for spec in specs for option in spec.split("|")}
        classes = {}
        for owner in sorted(wanted):
            while owner in info["classes"] and owner not in classes:
                parent, members = info["classes"][owner]
                classes[owner] = [parent, sorted(lookup.intersection(members))]
                owner = parent
        compact[pkg] = {**info, "classes": classes}
    if evaluate(data) != evaluate(compact):
        raise ValueError("Snapshot changed scan results")
    return compact


def render(rows, output):
    output.mkdir(exist_ok=True, parents=True)
    (output/"results.json").write_text(json.dumps(rows, ensure_ascii=False, indent=2), encoding="utf-8")
    parts = ['''<!doctype html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>OppoPods · 澎湃系统兼容性</title>
<style>
body{background:#f3f6f8;color:#142838;font:15px/1.65 system-ui,sans-serif;margin:4vw auto;max-width:1360px;padding:0 18px}
h1{font-size:clamp(23px,4vw,34px);margin:6px 0}small,p{color:#526675}header{letter-spacing:2px;color:#00695e;font-weight:700}
section,details{background:white;border-radius:14px;margin:12px 0;overflow:auto;padding:14px}
table{border-collapse:collapse;width:100%;white-space:nowrap}th,td{padding:10px 7px;text-align:left;border-bottom:1px solid #eaf0f3}
th{font-size:13px;color:#506375}b{display:inline-block;padding:2px 7px;border-radius:6px;color:#995300;background:#fff0d7;font-size:13px}
.ok{color:#096151;background:#d9f6ea}.miss{color:#932c38;background:#ffe0df}summary{cursor:pointer;font-weight:600}
code{display:block;overflow-wrap:anywhere;margin:3px;background:#f3f6f8;padding:6px;font-size:12px}
details details{border:1px solid #e0e8ec;padding:9px}a{color:#126055}
</style><header>OPPOPODS　/　HYPEROS 3 · 4</header><h1>系统组件兼容性检查</h1>
<p>静态检查仅核对选定的类、方法、字段和资源。实际注入、布局、连接和声音仍需真机确认。展开样本可查组件版本、摘要和缺失项。</p>
<section><table><tr><th>系统样本</th>''']
    parts.extend(f"<th>{escape(k)}</th>" for k in RULES)
    parts.append("</tr>")
    def badge(state):
        color = "ok" if state == "匹配" else "miss" if state in ("未匹配", "无样本") else ""
        return f'<b class="{color}">{escape(state)}</b>'
    for i, row in enumerate(rows):
        soc = " · "+escape(row["soc"]) if row.get("soc") else ""
        android = row["components"].get(BT, {}).get("version", "?")
        parts.append(f'<tr><td><a href="#s{i}">{escape(row["model"])}</a><br>'
                     f'<small>{escape(row["os"])} · Android {escape(android)}{soc}</small></td>')
        parts.extend("<td>"+badge(v["status"])+"</td>" for v in row["features"].values())
        parts.append("</tr>")
    parts.append('''</table></section>
<p>模块回退表示原生服务缺少接口，符合显示条件时改用模块弹窗。部分接口表示旧版缺少运行信息或空间音频等接口。旧版控件由模块按机型补充，须核对设备地址及布局。精简卡片仅适配耳机图片及更多设置入口。</p>''')
    for i, row in enumerate(rows):
        parts.append(f'<details id="s{i}"><summary>{escape(row["model"])}　{escape(row["os"])}</summary>')
        for pkg, meta in row["components"].items():
            parts.append(f'<p>{escape(pkg)} · {escape(meta["version"])} ({escape(meta["code"])})</p>'
                         f'<code>SHA-256　{escape(meta["sha256"])}</code>')
        for feature, item in row["features"].items():
            parts.append(f'<details><summary>{badge(item["status"])}　{escape(feature)}　{escape(item["route"])}</summary>')
            for key, label in (("missing", "缺失"), ("matched", "命中")):
                parts.extend(f"<code>{label}　{escape(x)}</code>" for x in item[key])
            parts.append("</details>")
        parts.append("</details>")
    parts.append("""<script>
document.querySelectorAll("a[href^='#s']").forEach(a=>a.onclick=()=>{
  document.getElementById(a.hash.slice(1)).open=true
})
</script>""")
    (output/"index.html").write_text("".join(parts)+"</html>", encoding="utf-8")


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--apk-dir", type=Path, help="One directory with four <package>.apk files")
    args.add_argument("--verify-library", type=Path, help="Rescan original APKs under <library>/<OS version>/")
    args.add_argument("--model")
    args.add_argument("--os", help="Full OS3.x or OS4.x build")
    args.add_argument("--aapt2", default="aapt2")
    args.add_argument("--out", type=Path)
    args.add_argument("--snapshot", type=Path, help="Create a new, reviewable sample file")
    opt = args.parse_args()
    if opt.apk_dir and opt.verify_library:
        args.error("Choose a single sample or a reference library")
    if opt.apk_dir:
        if not (opt.model and opt.os and re.match(r"^OS[34]\.", opt.os)):
            args.error("Provide --model and --os OS3.x/OS4.x")
        samples = [{"model": opt.model, "os": opt.os, "data": snapshot(scan(opt.apk_dir, opt.aapt2))}]
        if opt.snapshot:
            with opt.snapshot.open("x", encoding="utf-8") as f:
                json.dump(samples, f, ensure_ascii=False, indent=2)
    else:
        if opt.snapshot or opt.model or opt.os:
            args.error("Sample options require --apk-dir")
        samples = json.loads(BASELINE.read_text(encoding="utf-8"))
    rows, failed = [], False
    for sample in samples:
        data = sample["data"]
        if opt.verify_library:
            actual = snapshot(scan(opt.verify_library/sample["os"], opt.aapt2))
            if actual != data:
                print("Component or snapshot mismatch:", sample["os"])
                failed = True
            data = actual
        features = evaluate(data)
        meta = {p: {k: v for k, v in info.items() if k != "classes"} for p, info in data.items()}
        rows.append({"model": sample["model"], "os": sample["os"], "soc": sample.get("soc"), "components": meta, "features": features})
        states = [v["status"] for v in features.values()]
        print(sample["model"], sample["os"], " / ".join(states))
        failed |= any(s in ("未匹配", "无样本") for s in states)
        if not opt.apk_dir:
            failed |= sample["expected"] != {k: v["status"] for k, v in features.items()}
    if not opt.apk_dir:
        builds = {s["os"] for s in samples}
        failed |= len(builds) != len(samples) or not all(any(b.startswith(prefix) for b in builds)
                                                          for prefix in ("OS3.", "OS4."))
    folder = "hyperos-scan" if opt.apk_dir else "hyperos-library" if opt.verify_library else "hyperos-compat"
    output = opt.out or ROOT/"outputs"/folder
    render(rows, output)
    print(output/"index.html")
    return int(failed or not rows)


if __name__ == "__main__":
    raise SystemExit(main())
