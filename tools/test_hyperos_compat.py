"""Fault injection uses only the minimal reviewed OS snapshots."""
import json
import unittest

import hyperos_compat as h


class CompatibilityTest(unittest.TestCase):
    def setUp(self):
        self.rows = json.loads(h.BASELINE.read_text(encoding="utf-8"))
        self.data = next(row["data"] for row in self.rows if row["os"] == "OS4.0.5.0.XOCCNXM")

    def test_reference_matrix(self):
        self.assertTrue({"OS3", "OS4"} <= {row["os"].split(".")[0] for row in self.rows})
        self.assertTrue({"15", "16", "17"} <= {row["data"][h.BT]["version"] for row in self.rows})
        for row in self.rows:
            actual = {k: item["status"] for k, item in h.evaluate(row["data"]).items()}
            self.assertEqual(row["expected"], actual, row["os"])

    def test_wrong_parameter_same_arity(self):
        owner = h.BT + ".a2dp.A2dpService"
        methods = self.data[h.BT]["classes"][owner][1]
        methods.remove(f"handleConnectionStateChanged({h.D}II)V")
        methods.append(f"handleConnectionStateChanged({h.D}JI)V")
        result = h.evaluate(self.data)
        self.assertEqual("未匹配", result["连接"]["status"])
        self.assertEqual("匹配", result["A2DP"]["status"])

    def test_wrong_result_and_staticness(self):
        owner = "com.android.settingslib.bluetooth.CachedBluetoothDevice"
        self.data[h.SET]["classes"][owner][1] = [f"isSupportedCodec({h.S}{h.S})I",
                                                f"static isSupportedCodec({h.S}{h.S})Z"]
        self.assertEqual("未匹配", h.evaluate(self.data)["设置 LHDC"]["status"])

    def test_inherited_popup_fields(self):
        classes = self.data[h.MI]["classes"]
        parent = classes[h.CTRL][0]
        self.assertEqual("匹配", h.evaluate(self.data)["原生弹窗"]["status"])
        classes[parent][1].remove("mView:Landroid/view/View;")
        self.assertEqual("未匹配", h.evaluate(self.data)["原生弹窗"]["status"])

    def test_missing_component(self):
        del self.data[h.MI]
        self.assertEqual("无样本", h.evaluate(self.data)["原生弹窗"]["status"])

    def test_missing_resource(self):
        self.data[h.LINK]["classes"]["@id"][1].remove("anc_select_card")
        self.assertEqual("未匹配", h.evaluate(self.data)["详情布局"]["status"])

    def test_unrelated_missing_symbol_is_not_legacy_layout(self):
        data = next(r["data"] for r in self.rows if r["model"] == "Xiaomi Civi 3")
        data[h.LINK]["classes"]["@id"][1].remove("battery_card")
        self.assertEqual("未匹配", h.evaluate(data)["详情布局"]["status"])

    def test_missing_controller_is_not_proof_of_unsupported_service(self):
        del self.data[h.MI]["classes"][h.CTRL]
        self.assertEqual("未匹配", h.evaluate(self.data)["原生弹窗"]["status"])

    def test_le_callback_variants_and_wrong_signature(self):
        rules = h.RULES["LE 回调"][1]
        for owner, signature in ((h.A, rules[h.A][1]), (h.REMOTE, rules[h.REMOTE][0]), (h.VC, rules[h.VC][0])):
            for variant in signature.split("|"):
                data = next(r["data"] for r in self.rows if variant in r["data"][h.BT]["classes"][owner][1])
                methods = data[h.BT]["classes"][owner][1]
                methods.remove(variant)
                methods.append("static " + variant)
                self.assertEqual("未匹配", h.evaluate(data)["LE 回调"]["status"])
                methods.remove("static " + variant)
                methods.append(variant)

    def test_lite_requires_exact_card_binding_and_artwork(self):
        for suffix, layout in (("VNQCNXM", h.LITE), ("WOQMIXM", h.LITE_GLOBAL)):
            data = next(r["data"] for r in self.rows if r["os"].endswith(suffix))
            classes = data[h.LINK]["classes"]
            for owner, names in layout.items():
                for name in names:
                    classes[owner][1].remove(name)
                    self.assertEqual("未匹配", h.evaluate(data)["详情布局"]["status"])
                    classes[owner][1].append(name)
            classes[h.MX+"service.MxBluetoothService"][1].remove(f"switchToHeadsetActivity({h.D})V")
            self.assertEqual("未匹配", h.evaluate(data)["耳机控制"]["status"])

    def test_generic_card_requires_both_rows_and_both_controls(self):
        data = next(r["data"] for r in self.rows if r["os"].endswith("WNOCNXM"))
        ids = data[h.LINK]["classes"]["@id"][1]
        for name in h.GENERIC_ROWS:
            ids.remove(name)
            self.assertEqual("未匹配", h.evaluate(data)["详情布局"]["status"])
            ids.append(name)

    def test_broken_modern_host_is_not_lite(self):
        classes = self.data[h.LINK]["classes"]
        classes[h.HOST][1].clear()
        self.assertEqual("未匹配", h.evaluate(self.data)["详情布局"]["status"])

    def test_wrong_dex_header(self):
        with self.assertRaises(ValueError):
            list(h.definitions(b"invalid", lambda _: True))


if __name__ == "__main__":
    unittest.main()
