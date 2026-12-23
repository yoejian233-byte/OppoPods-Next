package moe.chenxy.oppopods.hook.milink

import moe.chenxy.oppopods.hook.HyperCompatibility
import moe.chenxy.oppopods.hook.HookHealth
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.artwork.EarphonePref
import moe.chenxy.oppopods.artwork.PodImagePrefs
import moe.chenxy.oppopods.artwork.PodImageResource
import moe.chenxy.oppopods.bluetooth.isOppoEarphoneName
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.HookContext
import moe.chenxy.oppopods.hook.HookResourceResolver
import moe.chenxy.oppopods.hook.Log
import moe.chenxy.oppopods.hook.callMethod
import moe.chenxy.oppopods.hook.getObjectField
import moe.chenxy.oppopods.hook.setObjectField
import moe.chenxy.oppopods.pods.DeviceCapabilities
import moe.chenxy.oppopods.pods.Tier1FeatureState
import moe.chenxy.oppopods.pods.LinkAudio
import moe.chenxy.oppopods.pods.detectDeviceCapabilities
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.sendPodControl
import moe.chenxy.oppopods.utils.spatialHiResMessage
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import moe.chenxy.oppopods.utils.miuiStrongToast.data.PodParams

@SuppressLint("MissingPermission")
object MiLinkServiceHook : HookContext() {
    internal const val TAG = "OppoPods-MiLink"
    private const val PREFS_NAME = "oppopods_milink_state"

    private val knownOppoAddresses = ConcurrentHashMap.newKeySet<String>()
    internal val store = MiLinkDeviceStore()
    internal var context: Context? = null
    private var receiverRegistered = false
    internal var lastAncBatteryController: Any? = null
    internal var lastProfileContext: Any? = null
    private var gameModeIcon: Drawable? = null
    private val spatialAudioHook = MiLinkSpatialAudioHook(this)

    private var ancDepthBar: AncDepthBar? = null
    private var transparencyBar: TransparencyBar? = null
    private var findDeviceBar: FindDeviceBar? = null
    private var windRow: TextView? = null
    private var ancSelectRow: ViewGroup? = null
    private var currentCardAddress: String? = null
    private var currentCardName: String? = null

    private val cardArtworkCache = LinkedHashMap<String, Pair<String, Bitmap>>()

    override fun onHook() {
        HookHealth.guard("MiLink.hookContextEntry").run(Unit) { hookContextEntry() }
        HookHealth.guard("MiLink.hookMxBluetoothRuntime").run(Unit) { hookMxBluetoothRuntime() }
        HookHealth.guard("MiLink.hookHeadsetRuntimeDisplay").run(Unit) { hookHeadsetRuntimeDisplay() }
        HookHealth.guard("MiLink.spatialAudioHook.hookCirculateHeadsetServiceInfo").run(Unit) { spatialAudioHook.hookCirculateHeadsetServiceInfo() }
        HookHealth.guard("MiLink.hookGameModeCard").run(Unit) { hookGameModeCard() }
        HookHealth.guard("MiLink.hookSwitchToOppoPods").run(Unit) { hookSwitchToOppoPods() }
        HookHealth.guard("MiLink.hookCardPressFeedback").run(Unit) { hookCardPressFeedback() }
        HookHealth.guard("MiLink.hookDetailArtwork").run(Unit) { hookDetailArtwork() }
        HookHealth.guard("MiLink.hookCardHost").run(Unit) { hookCardHost() }
    }

    private fun attachContext(ctx: Context?) {
        val appCtx = ctx?.applicationContext ?: ctx ?: return
        context = appCtx
        runCatching {
            moe.chenxy.oppopods.pods.DeviceModelRegistry.ensureLoaded(appCtx)
            store.attachPrefs(appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        }
    }

    /**
     * 保留 MiLink 原生详情卡片结构，仅在降噪控制行下方注入缺失的 OPPO 降噪深度与通透人声增强行；
     * 若当前机型不支持主动降噪（如 Enco Clip2），则隐藏原生降噪行与扩展行。
     */
    private fun hookCardHost() {
        val modern = runCatching {
            findClass("com.milink.util.MaterialUtils").getDeclaredMethod("b", View::class.java)
        }.getOrNull()?.takeIf {
            java.lang.reflect.Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE
        }
        if (modern != null) {
            hookAfter(modern) {
                val host = args[0] as? ViewGroup ?: return@hookAfter
                if (isHeadsetsControl(host)) host.post { installAncDepthBar(host) }
            }
            HookHealth.note("详情布局", "MaterialUtils")
            return
        }
        // MiLink 17 has no MaterialUtils.b. Observe the detail itself, never the recycled list.
        val owner = try {
            findClass("com.miui.circulateplus.world.headset.HeadSetsDetail")
        } catch (_: ClassNotFoundException) {
            hookLiteCard()
            return
        }
        fun bind(view: View?) {
            val root = view as? ViewGroup ?: return
            root.post {
                legacyCardGuard.run(Unit) {
                    if (!root.isAttachedToWindow) return@run
                    val host = findChildByName(root, "headsets_control") as? LinearLayout ?: return@run
                    if (host.orientation != LinearLayout.VERTICAL || findChildByName(host, "headset_title") == null ||
                        findChildByName(host, "battery_card") == null || findChildByName(host, "anc_card") == null
                    ) return@run
                    installAncDepthBar(host)
                }
            }
        }
        hookAfter(HyperCompatibility.exactInstance(owner, "onAttachedToWindow", Void.TYPE)) {
            bind(instance as? View)
        }
        HookHealth.note("详情布局", "HeadSetsDetail")
        hookAfter(HyperCompatibility.exactInstance(owner, "setHeadsetDeviceInfo", Void.TYPE,
            findClass("com.miui.circulate.api.protocol.headset.HeadsetDeviceInfo"))) {
            bind(instance as? View)
        }
    }

    // Lite uses BluetoothCardView for many device types. Its own bind resets title and icon.
    private fun hookLiteCard() {
        val owner = findClass("com.miui.circulate.world.sticker.BluetoothCardView")
        val bind = owner.declaredMethods.single {
            !java.lang.reflect.Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE &&
                HyperCompatibility.liteBind(it.name, it.parameterTypes.map { type -> type.name })
        }
        hookAfter(bind) {
            val host = instance as? ViewGroup ?: return@hookAfter
            if (viewResourceName(host, host.id) != "device_card") return@hookAfter
            val more = findChildByName(host, "circulate_bluetooth_card_more_setting") ?: return@hookAfter
            // Restore MiLink's listener before considering a recycled card for a different device.
            val previous = getObjectField(getObjectField(more, "mListenerInfo"), "mOnClickListener")
            if (previous is CompactSettings) more.setOnClickListener(previous.original)
            val type = getObjectField(args[0] ?: return@hookAfter, "devicesType")
            if (type != "Headset" && type != "btHeadset") return@hookAfter
            bindCompactDetail(host, lite = true)
        }
        HookHealth.note("详情布局", "BluetoothCardView 精简卡片，仅图片与更多设置")
    }

    private val legacyCardGuard = HookHealth.guard("MiLink.旧版详情")

    private fun isHeadsetsControl(view: View): Boolean =
        view is ViewGroup && runCatching { view.resources.getResourceEntryName(view.id) }
            .getOrNull() == "headsets_control"

    private fun installAncDepthBar(host: ViewGroup) {
        runCatching {
            attachContext(host.context)
            var content = cardContentOf(host)
            PressFeedback.attachTree(content)
            val cardName = findCardOppoName(host)
            val cardAddress = cardName?.let(::resolveAddressForCard)
            if (cardName == null || cardAddress == null) {
                releaseLegacyControls(content)
                ancDepthBar?.let { bar -> (bar.parent as? ViewGroup)?.removeView(bar) }
                transparencyBar?.let { bar -> (bar.parent as? ViewGroup)?.removeView(bar) }
                findDeviceBar?.let { bar -> (bar.parent as? ViewGroup)?.removeView(bar) }
                ancDepthBar = null
                transparencyBar = null
                findDeviceBar = null
                windRow?.let { (it.parent as? ViewGroup)?.removeView(it) }
                windRow = null
                ancSelectRow = null
                currentCardAddress = null
                currentCardName = null
                return
            }
            // The UI process can bind a detail without creating the Bluetooth SDK factory.
            registerStatusReceiver(host.context)
            // HookEntry observes config_json. Recheck at a fresh bind, never per getter.
            if (currentCardAddress != cardAddress || ancSelectRow?.isAttachedToWindow != true) {
                runCatching { refreshConfig() }
            }
            val legacy = findChildByName(host, "anc_select_card") == null
            if (legacy && content === host) {
                content = legacyControls(host) ?: return
            }
            applyDetailArtwork(host, cardName, if (legacy) "circulate_headset_icon" else "device_item")
            if (!legacy) pinDetailHeader(host, content)
            currentCardAddress = cardAddress
            currentCardName = cardName
            val anchor = findAncSelectRow(content) ?: run {
                Log.w(TAG, "anc_select_card not found")
                return
            }
            val caps = panelCapabilities(cardAddress, cardName)
            syncCardOptions(content, MiLinkCardOptions.from(caps, ConfigManager.milinkCardFeatures()))
            if (!caps.ancSupported) {
                anchor.visibility = View.GONE
            }
            val existing = ancDepthBar
            if (existing != null && existing.parent === content && ancSelectRow === anchor) {
                refreshAncExtras()
                return
            }
            val bar = AncDepthBar(content.context) { status ->
                val targetAddress = findCardOppoName(host)?.let(::resolveAddressForCard)
                if (targetAddress != null) store.update(targetAddress, makeActive = true) {
                    it.copy(anc = status, ancDepthHint = status)
                }
                if (targetAddress != null) {
                    sendOppoAnc(status, targetAddress)
                    sendAncChanged(status, targetAddress)
                }
                refreshAncExtras()
            }
            val vocalBar = TransparencyBar(content.context) { enabled ->
                val targetAddress = findCardOppoName(host)?.let(::resolveAddressForCard)
                if (targetAddress != null) store.update(targetAddress, makeActive = true) {
                    it.copy(transparencyVocal = enabled)
                }
                if (targetAddress != null) sendTransparencyVocal(enabled, targetAddress)
                refreshAncExtras()
            }
            val findBar = FindDeviceBar(content.context) {
                findCardOppoName(host)?.let(::resolveAddressForCard)?.let(::toggleFindDevice)
            }
            val density = content.resources.displayMetrics.density
            fun rowParams() = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (8 * density).toInt() }
            val anchorIndex = content.indexOfChild(anchor)
            content.addView(bar, anchorIndex + 1, rowParams())
            content.addView(vocalBar, anchorIndex + 2, rowParams())
            val moreId = content.resources.getIdentifier(
                "headset_more_settings",
                "id",
                content.context.packageName,
            )
            val more = content.findViewById<View>(moreId)
            val findIndex = if (more != null) content.indexOfChild(more) else content.childCount
            content.addView(findBar, findIndex, rowParams())
            windRow?.let { (it.parent as? ViewGroup)?.removeView(it) }
            windRow = null
            ancDepthBar = bar
            transparencyBar = vocalBar
            findDeviceBar = findBar
            ancSelectRow = anchor
            moveGameModeRowToBottom(content)
            refreshAncExtras()
            Log.i(TAG, "anc extras injected at ${content.indexOfChild(bar)}/${content.childCount} address=$cardAddress ancSupported=${caps.ancSupported}")
        }.onFailure { Log.w(TAG, "install anc extras failed", it) }
    }

    /**
     * 模块将 MiLink 的查找耳机卡片复用为游戏模式入口，并将其移至原生「更多设置」上方。
     */
    private fun moveGameModeRowToBottom(content: ViewGroup) {
        val id = content.resources.getIdentifier(
            "mi_audio_ring_card",
            "id",
            content.context.packageName,
        )
        val card = content.findViewById<View>(id) ?: return
        var target: View = card
        while (target.parent is ViewGroup && target.parent !== content) {
            target = target.parent as View
        }
        if (target.parent !== content) return
        val moreId = content.resources.getIdentifier(
            "headset_more_settings",
            "id",
            content.context.packageName,
        )
        val more = content.findViewById<View>(moreId)
        content.removeView(target)
        val insertAt = if (more != null && more.parent === content) {
            content.indexOfChild(more)
        } else {
            content.childCount
        }
        content.addView(target, insertAt)
        val density = content.resources.displayMetrics.density
        (target.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
            lp.topMargin = (8 * density).toInt()
            lp.bottomMargin = 0
            target.layoutParams = lp
        }
        Log.i(TAG, "game mode row moved above more settings (index=$insertAt)")
    }

    private fun findAncSelectRow(content: ViewGroup): ViewGroup? {
        val anchor = findChildByName(content, "anc_select_card") ?: findChildByName(content, "anc_card")
        return (anchor as? ViewGroup)?.takeIf { it.parent === content && content is LinearLayout }
    }

    // MiLink 17 places title and battery above a flat list of controls. Wrap only the verified structure.
    private fun legacyControls(host: ViewGroup): ViewGroup? {
        if (host !is LinearLayout || host.orientation != LinearLayout.VERTICAL) return null
        val battery = findChildByName(host, "battery_card") ?: return null
        val anchor = findChildByName(host, "anc_card") as? ViewGroup ?: return null
        if (host.indexOfChild(battery) != 1 || host.indexOfChild(anchor) <= 1 ||
            findChildByName(host.getChildAt(0), "headset_title") == null ||
            findChildByName(anchor, "anc_noise_cancel") == null || findChildByName(anchor, "anc_off") == null
        ) return null
        val content = LinearLayout(host.context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(host.context).apply {
            addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val rows = (2 until host.childCount).map(host::getChildAt)
        try {
            for (row in rows) {
                host.removeView(row)
                content.addView(row)
            }
            val ids = listOf("mi_audio_ring_card", "mi_audio_effect_card", "audio_ring_card",
                "audio_ringing_view", "audio_effect_card", "audio_effect_view")
                .filter { findChildByName(content, it) != null }.toSet()
            if (HyperCompatibility.needsLegacyControls(ids)) {
                val controls = LinearLayout(host.context).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = View.GONE
                }
                content.setTag(LEGACY_KEY, controls)
                content.addView(controls, content.indexOfChild(anchor) + 1)
                HookHealth.note("旧版控件", "按耳机能力补充空间音频和游戏模式")
            }
            host.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
        } catch (failure: Exception) {
            host.removeView(scroll)
            for (row in rows) {
                (row.parent as? ViewGroup)?.removeView(row)
                host.addView(row)
            }
            throw failure
        }
        return content
    }

    private const val LEGACY_KEY = 0x4F504F53

    // MiLink 17.1 has neither a spatial nor a ring card. Never borrow another device's state.
    // 17.2.0 has generic find/effect rows but lacks the headset-specific controller.
    // Hide only while our replacement is bound. Restore the host's state on card reuse.
    private const val LEGACY_VISIBILITY = 0x4F504F54

    private fun genericRows(content: ViewGroup, hide: Boolean) {
        for (id in listOf("audio_ring_card", "audio_effect_card")) {
            val row = findChildByName(content, id) ?: continue
            val saved = row.getTag(LEGACY_VISIBILITY) as? Int
            if (hide) {
                if (saved == null) row.setTag(LEGACY_VISIBILITY, row.visibility)
                if (row.visibility != View.GONE) row.visibility = View.GONE
            } else if (saved != null) {
                if (row.visibility == View.GONE) row.visibility = saved
                row.setTag(LEGACY_VISIBILITY, null)
            }
        }
    }

    private fun releaseLegacyControls(content: ViewGroup) {
        val controls = content.getTag(LEGACY_KEY) as? View ?: return
        controls.visibility = View.GONE
        if (content.getTag(CARD_OPTIONS_KEY) != null) content.setTag(CARD_OPTIONS_KEY, false)
        genericRows(content, false)
    }

    private fun updateLegacyControls(
        controls: LinearLayout, host: View, state: MiLinkDeviceState?, options: MiLinkCardOptions,
    ) {
        controls.visibility = View.GONE
        if (state == null || !state.connected || !matchesCurrentCard(state.address)) return
        val model = listOf(state.address, options, state.gameMode, state.spatialAudioMode)
        if (controls.tag != model) {
            controls.removeAllViews()
            fun add(label: String, action: (MiLinkDeviceState) -> Unit) {
                controls.addView(TextView(controls.context).apply {
                    text = label
                    textSize = 15f
                    gravity = android.view.Gravity.CENTER
                    val padding = (14 * resources.displayMetrics.density).toInt()
                    setPadding(padding, padding, padding, padding)
                    setOnClickListener {
                        legacyCardGuard.run(Unit) {
                            val address = findCardOppoName(host)?.let(::resolveAddressForCard) ?: return@run
                            if (address != state.address || !matchesCurrentCard(address)) return@run
                            val latest = store.stateFor(address)?.takeIf { it.connected } ?: return@run
                            action(latest)
                        }
                    }
                }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            if (options.spatial) {
                val label = listOf("关闭", "沉浸声", "头部追踪").getOrNull(state.spatialAudioMode) ?: "未知"
                add("空间音频  ·  $label") { latest ->
                    if (spatialAudioPanelEnabled(latest.address)) {
                        val caps = panelCapabilities(latest.address, latest.deviceName)
                        val next = (latest.spatialAudioMode + 1) % (if (caps.spatialAudioSupported) 3 else 2)
                        sendOppoSpatialAudio(next, latest.address, host.context)
                    }
                }
            }
            if (options.game) {
                add(if (state.gameMode) "游戏模式  ·  已开启" else "游戏模式  ·  已关闭") { latest ->
                    if (gameModePanelEnabled(latest.address)) sendOppoGameMode(!latest.gameMode, latest.address, host.context)
                }
            }
            controls.tag = model
        }
        if (controls.childCount > 0) controls.visibility = View.VISIBLE
    }

    private fun cardContentOf(host: ViewGroup): ViewGroup {
        var scroll: ViewGroup? = null
        fun walk(view: View) {
            if (scroll != null || view !is ViewGroup) return
            if (view is android.widget.ScrollView) {
                scroll = view
                return
            }
            for (index in 0 until view.childCount) walk(view.getChildAt(index))
        }
        walk(host)
        val scrollView = scroll ?: return host
        return (scrollView.getChildAt(0) as? ViewGroup) ?: scrollView
    }

    // The stock holder binds rows again after attach. Reapply the latest model
    // when the layout changes, before the next frame, without polling Bluetooth.
    private const val CARD_OPTIONS_KEY = 0x4F504F51

    private fun syncCardOptions(content: ViewGroup, options: MiLinkCardOptions) {
        val first = content.getTag(CARD_OPTIONS_KEY) == null
        content.setTag(CARD_OPTIONS_KEY, options)
        if (first) {
            val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                val latest = content.getTag(CARD_OPTIONS_KEY) as? MiLinkCardOptions
                if (latest != null && content.isAttachedToWindow) refreshGuard.run(Unit) { applyCardOptions(content, latest) }
            }
            content.viewTreeObserver.addOnGlobalLayoutListener(listener)
            content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                    v.setTag(CARD_OPTIONS_KEY, null)
                    v.removeOnAttachStateChangeListener(this)
                }
            })
        }
        applyCardOptions(content, options)
    }

    private fun applyCardOptions(content: ViewGroup, options: MiLinkCardOptions) {
        fun show(view: View?, visible: Boolean) {
            val target = if (visible) View.VISIBLE else View.GONE
            if (view != null && view.visibility != target) view.visibility = target
        }
        val spatial = findChildByName(content, "mi_audio_effect_select_card") as? ViewGroup
        val title = findChildByName(content, "mi_audio_effect_card_text") as? TextView
        if (findChildByName(content, "anc_select_card") == null) {
            show(findChildByName(content, "anc_card_title"), options.anc)
            show(findChildByName(content, "anc_card"), options.anc)
            show(findChildByName(content, "mi_audio_effect_card_title"), options.spatial)
            show(findChildByName(content, "mi_audio_effect_card"), options.spatial)
            show(findChildByName(content, "spatial_head_tracking"), options.tracking)
        }
        show(findChildByName(content, "anc_card_text"), options.anc)
        show(findChildByName(content, "anc_select_card"), options.anc)
        show(findChildByName(content, "mi_audio_ring_card"), options.game)
        // Preserve the original indices and listeners. MiLink 18.2 binds fixed, tracking, off.
        // Never hide an arbitrary child on a layout with a different structure.
        if (spatial != null && spatial.childCount == 3) {
            val middle = spatial.getChildAt(1)
            if (findChildByName(middle, "tools_text") != null) {
                show(middle, options.tracking)
            }
        }
        show(title, options.spatial)
        show(spatial, options.spatial)
        val replacement = content.getTag(LEGACY_KEY) as? View
        if (replacement != null) genericRows(content, replacement.visibility == View.VISIBLE)
        else if (!options.spatial) show(findChildByName(content, "audio_effect_card"), false)
    }

    // Attach lazily: do not change the child order of unrelated native cards.
    private fun renderWindRow(anchor: View?, address: String?, enabled: Boolean?) {
        val parent = anchor?.parent as? ViewGroup
        if (parent == null || address == null || enabled == null) {
            windRow?.visibility = View.GONE
            return
        }
        val row = windRow ?: TextView(parent.context).apply {
            val dp = resources.displayMetrics.density
            setTextColor(android.graphics.Color.WHITE)
            textSize = 14f
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((16*dp).toInt(), (14*dp).toInt(), (16*dp).toInt(), (14*dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x1AFFFFFF)
                cornerRadius = 20*dp
            }
            PressFeedback.attach(this)
            parent.addView(this, parent.indexOfChild(anchor), android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (8*dp).toInt() })
            windRow = this
        }
        row.visibility = View.VISIBLE
        row.text = if (enabled) "抗风噪　已开启" else "抗风噪　已关闭"
        row.setOnClickListener {
            val name = findCardOppoName(row.rootView) ?: return@setOnClickListener
            if (resolveAddressForCard(name) != address || row !== windRow) return@setOnClickListener
            val current = store.stateFor(address) ?: return@setOnClickListener
            if (!current.connected || current.windReduction != enabled ||
                panelCapabilities(address, name).tier1.linkAudio != LinkAudio.ANC_NECK) return@setOnClickListener
            row.context.sendPodControl(Intent(OppoPodsAction.ACTION_LINK_WIND_SET).apply {
                putExtra("address", address)
                putExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, !enabled)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
    }

    private val refreshGuard = HookHealth.guard("MiLink.控件刷新")

    private val refreshHandler by lazy { Handler(Looper.getMainLooper()) }
    private val refreshQueued = AtomicBoolean()
    private val refreshControls = Runnable {
        refreshQueued.set(false)
        // Read the latest bound card on the main thread, never a captured device.
        if (ancSelectRow?.isAttachedToWindow == true) {
            refreshGuard.run(Unit) { refreshAttachedControls() }
        }
    }

    private fun refreshAncExtras() {
        if (refreshQueued.compareAndSet(false, true) && !refreshHandler.post(refreshControls)) {
            refreshQueued.set(false)
        }
    }

    private fun refreshAttachedControls() {
        val bar = ancDepthBar
        val vocalBar = transparencyBar
        val findBar = findDeviceBar
        if (bar == null || vocalBar == null) return
        if (bar.parent == null || vocalBar.parent == null) return
        val row = ancSelectRow ?: return
        var root: View = row
        while (!isHeadsetsControl(root) && root.parent is View) root = root.parent as View
        val cardName = findCardOppoName(root)
        val cardAddress = cardName?.let(::resolveAddressForCard)
        if (cardName == null || cardAddress == null) {
            currentCardAddress = null
            currentCardName = null
            (row.parent as? ViewGroup)?.let(::releaseLegacyControls)
            bar.visibility = View.GONE
            vocalBar.visibility = View.GONE
            findBar?.visibility = View.GONE
            windRow?.visibility = View.GONE
            return
        }
        currentCardAddress = cardAddress
        currentCardName = cardName
        val state = store.stateFor(cardAddress)
        val caps = panelCapabilities(cardAddress, cardName)

        val options = MiLinkCardOptions.from(caps, ConfigManager.milinkCardFeatures())
        (row.parent as? ViewGroup)?.let {
            val controls = it.getTag(LEGACY_KEY) as? LinearLayout
            if (controls != null) legacyCardGuard.run(Unit) {
                updateLegacyControls(controls, root, state, options)
            }
            if (controls == null && options.game && state != null && root.isAttachedToWindow) {
                findChildByName(it, "mi_audio_ringing_view")?.let { view ->
                    val title = synergyTitle(view)
                    if (title?.text?.toString() == GAME_TITLE) {
                        syncGameModeRow(view, title, state.gameMode)
                        bindGameModeClick(view)
                    }
                }
            }
            syncCardOptions(it, options)
        }
        val wind = state?.windReduction?.takeIf {
            state.connected && caps.tier1.linkAudio == LinkAudio.ANC_NECK
        }
        renderWindRow(findBar, cardAddress, wind)
        findBar?.let {
            it.visibility = if (options.find || state?.findRinging == true) View.VISIBLE else View.GONE
            if (it.visibility == View.VISIBLE) it.render(state?.findRinging == true)
        }

        if (!options.anc) {
            // 无降噪机型（如 Clip2）隐藏原生降噪栏与深度/通透扩展行
            row.visibility = View.GONE
            bar.visibility = View.GONE
            vocalBar.visibility = View.GONE
            return
        }

        row.visibility = View.VISIBLE
        val selection = nativeAncSelection(row)
        if (selection == 1) {
            val anc = state?.anc ?: 1
            var depthHint = state?.ancDepthHint ?: 0
            if (anc in 5..8 && depthHint != anc) {
                depthHint = anc
                store.update(cardAddress) { it.copy(ancDepthHint = anc) }
            }
            val choices = if (caps.adaptiveSupported) listOf(4) + options.depths else options.depths
            bar.render(choices, if (anc in 4..8) anc else depthHint)
        } else {
            bar.visibility = View.GONE
        }
        if (selection == 0 && options.voicePassthrough) {
            vocalBar.visibility = View.VISIBLE
            vocalBar.render(state?.transparencyVocal == true)
        } else {
            vocalBar.visibility = View.GONE
        }
    }

    /** 原生 ANC 行顺序：0 = 通透，1 = 降噪，2 = 关闭。 */
    private fun nativeAncSelection(row: ViewGroup): Int {
        for (index in 0 until row.childCount) {
            val child = row.getChildAt(index)
            if (!child.isSelected) continue
            return when (findText(child)) {
                "通透" -> 0
                "降噪" -> 1
                "关闭" -> 2
                else -> index.coerceIn(0, 2)
            }
        }
        return -1
    }

    /** 在视图树中查找正在展示的 OPPO 耳机名称。 */
    private fun findCardOppoName(root: View?): String? {
        if (root == null) return null
        val title = (findChildByName(root, "headset_device_name") as? TextView)?.text?.toString()?.trim()
        val legacyTitle = (findChildByName(root, "headset_title") as? TextView)?.text?.toString()?.trim()
        if (title.isNullOrEmpty() && !legacyTitle.isNullOrEmpty() && isOppoEarphoneName(legacyTitle, context)) return legacyTitle
        if (!title.isNullOrEmpty()) return title.takeIf { isOppoEarphoneName(it, context) }
        var matched: String? = null
        fun walk(view: View) {
            if (matched != null) return
            if (view is TextView) {
                val text = view.text?.toString()?.trim().orEmpty()
                if (text.isNotBlank() && isOppoEarphoneName(text)) {
                    matched = text
                    return
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) walk(view.getChildAt(index))
            }
        }
        walk(root)
        return matched
    }

    private fun resolveAddressForCard(cardName: String): String? {
        val imagePrefs = runCatching { PodImagePrefs.load(prefs) }.getOrDefault(emptyList())
        val bonded = runCatching { bluetoothAdapter()?.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val bondedMatches = bonded.filter { device ->
            runCatching { device.alias?.trim().equals(cardName, ignoreCase = true) ||
                device.name?.trim().equals(cardName, ignoreCase = true)
            }.getOrDefault(false)
        }
        // X3 can have an extra LE-only, uncategorized bond with the same title.
        // Do not discard audio-class LE devices or resolve ambiguous headset names.
        val auxiliaryBle = bondedMatches.filter { device ->
            runCatching {
                device.type == BluetoothDevice.DEVICE_TYPE_LE &&
                    device.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.UNCATEGORIZED
            }.getOrDefault(false)
        }.map { it.address }.toSet()
        return store.resolveAddressForDeviceName(cardName, imagePrefs, bondedMatches.map { it.address }, auxiliaryBle)
            ?.also { knownOppoAddresses.add(it) }
    }

    private fun findText(view: View): String? {
        if (view is TextView) return view.text?.toString()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findText(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    // MiLink owns the collapsed control tiles and the expanded device list.
    // Only the image inside an OPPO headset detail may use our image.
    private fun hookDetailArtwork() {
        runCatching {
            hookAfter(findMethod("android.widget.ImageView", "setImageResource", Int::class.javaPrimitiveType!!)) {
                val view = instance as? ImageView ?: return@hookAfter
                val res = args[0] as? Int ?: return@hookAfter
                if (viewResourceName(view, res)?.startsWith("circulate_headset_icon") != true ||
                    viewResourceName(view, view.id) != "device_item") return@hookAfter
                var parent = view.parent as? ViewGroup
                while (parent != null && !isHeadsetsControl(parent)) parent = parent.parent as? ViewGroup
                val host = parent ?: run {
                    view.post { bindCompactDetail(view) }
                    return@hookAfter
                }
                val name = findCardOppoName(host) ?: return@hookAfter
                applyDetailArtwork(host, name)
            }
        }.onFailure { Log.w(TAG, "detail artwork refresh unavailable", it) }
    }

    private fun applyDetailArtwork(host: ViewGroup, name: String, imageId: String = "device_item") {
        runCatching {
            val target = findChildByName(host, imageId) as? ImageView ?: return
            val images = PodImagePrefs.load(prefs)
            val address = resolveAddressForCard(name) ?: return
            val image = MiLinkDeviceStore.detailArtwork(name, address, images) ?: return
            val bitmap = loadArtworkBitmap(host.context, image) ?: return
            target.setImageBitmap(bitmap)
            target.scaleType = ImageView.ScaleType.FIT_CENTER
        }.onFailure { Log.w(TAG, "detail artwork skipped", it) }
    }

    /** Move the existing title block, including live battery views, outside the controls.
     * The landscape layout already separates them. Leave unknown host layouts alone. */
    private fun pinDetailHeader(host: ViewGroup, content: ViewGroup) {
        if (host !is LinearLayout || host.orientation != LinearLayout.VERTICAL || host.childCount != 1) return
        val scroll = content.parent as? ScrollView ?: return
        if (scroll.parent !== host || viewResourceName(scroll, scroll.id) != "limited_scroll_view") return
        val header = content.getChildAt(0) as? ViewGroup ?: return
        if (findChildByName(header, "headset_device_name") == null ||
            findChildByName(header, "headset_battery_container") == null ||
            findChildByName(header, "device_item") == null ||
            findChildByName(header, "volume_bar") != null) return
        val maxId = host.resources.getIdentifier("circulate_headset_detail_scrollview_max_height_port",
            "dimen", host.resources.getResourcePackageName(host.id))
        if (maxId == 0) return
        val maxHeight = host.resources.getDimensionPixelSize(maxId) - host.paddingTop - host.paddingBottom
        if (header.height == 0 || host.rootView.height == 0) {
            header.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    v.removeOnLayoutChangeListener(this)
                    v.post { if (v.isAttachedToWindow && v.height > 0) pinDetailHeader(host, content) }
                }
            })
            return
        }
        val window = host.rootView.height - host.paddingTop - host.paddingBottom
        val budget = MiLinkDeviceStore.controlsHeight(maxHeight, window, header.height) ?: return

        // MiLink's MaxHeightScrollView measures the child with its own exact spec.
        // A normal ScrollView measures the full row stack even in a shorter viewport.
        val controls = object : ScrollView(host.context) {
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                // The translucent MiLink host disables clipChildren for card animations.
                // Restrict only this viewport so scrolled rows cannot paint over the photo.
                clipBounds = android.graphics.Rect(0, 0, w, h)
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = MiLinkDeviceStore.controlsHeight(maxHeight,
                    rootView.height - host.paddingTop - host.paddingBottom, header.measuredHeight) ?: budget
                val limit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    available
                } else minOf(available, MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
            }
        }.apply {
            id = scroll.id
            isVerticalScrollBarEnabled = scroll.isVerticalScrollBarEnabled
            overScrollMode = scroll.overScrollMode
        }
        content.removeView(header)
        scroll.removeView(content)
        host.removeView(scroll)
        controls.addView(content)
        host.addView(header)
        host.addView(controls, scroll.layoutParams)
    }

    private fun hookSwitchToOppoPods() {
        listOf(
            "com.xiaomi.mxbluetoothsdk.manager.MxBluetoothManager",
            "com.miui.headset.runtime.AncBatteryController",
        ).forEach { className ->
            runCatching {
                hookBefore(findMethod(className, "switchToHeadsetActivity", BluetoothDevice::class.java)) {
                    val device = args[0] as? BluetoothDevice ?: return@hookBefore
                    if (!isOppoPod(device)) return@hookBefore
                    val ctx = context ?: return@hookBefore
                    runCatching {
                        ctx.startActivity(Intent().apply {
                            action = moe.chenxy.oppopods.MainActivity.ACTION_OPEN_EARPHONES
                            setClassName(BuildConfig.APPLICATION_ID, BuildConfig.APPLICATION_ID + ".MainActivity")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            putExtra("address", device.address)
                            putExtra("device_name", deviceNameOf(device))
                            store.stateFor(device.address)?.productId?.let { putExtra("product_id", it) }
                        })
                        Log.i(TAG, "switchToHeadsetActivity -> OppoPods ${device.address}")
                    }.onFailure { Log.w(TAG, "open OppoPods failed", it) }
                    result = null
                }
            }.onFailure { Log.w(TAG, "hook $className.switchToHeadsetActivity skipped", it) }
        }
    }

    private fun hookContextEntry() {
        val factoryMethods = listOf(
            "getInstance",
            "getInstanceForIsMiTWS",
            "getInstanceForThirdParty",
            "getInstanceForAirpods",
        )
        listOf(
            "com.xiaomi.mxbluetoothsdk.service.MxBluetoothService",
            "com.xiaomi.mxbluetoothsdk.manager.MxBluetoothManager"
        ).forEach { className ->
            factoryMethods.forEach { methodName ->
                runCatching {
                    hookBefore(findMethod(className, methodName, Context::class.java)) {
                        registerStatusReceiver(args[0] as? Context)
                    }
                }.onFailure { Log.w(TAG, "hook $className.$methodName skipped", it) }
            }
        }
    }

    // MiLink 18.2 gives the non-playing headset a generic Bluetooth card.
    // Keep its native route controls. Only bind artwork and settings inside that card.
    private class CompactSettings(val host: ViewGroup, val titleId: String, val original: View.OnClickListener) : View.OnClickListener {
        override fun onClick(view: View) {
            val name = (findChildByName(host, titleId) as? TextView)?.text?.toString()?.trim()
            val mac = name?.takeIf { isOppoEarphoneName(it, context) }?.let(::resolveAddressForCard)
            if (mac == null) {
                original.onClick(view)
                return
            }
            runCatching {
                view.context.startActivity(Intent().apply {
                    action = moe.chenxy.oppopods.MainActivity.ACTION_OPEN_EARPHONES
                    setClassName(BuildConfig.APPLICATION_ID, BuildConfig.APPLICATION_ID + ".MainActivity")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("address", mac)
                    putExtra("device_name", name)
                    store.stateFor(mac)?.productId?.let { putExtra("product_id", it) }
                })
            }.onFailure { original.onClick(view) }
        }
    }

    private fun bindCompactDetail(card: View, lite: Boolean = false) {
        runCatching {
            if (!lite && !card.isAttachedToWindow) return
            // A window may contain several device_card views. Stay inside the card that triggered the bind.
            val host = generateSequence(card) { it.parent as? View }
                .firstOrNull { viewResourceName(it, it.id) == "device_card" } as? ViewGroup ?: return
            val more = findChildByName(host, "circulate_bluetooth_card_more_setting") ?: return
            val titleId = if (lite) "circulate_bluetooth_card_title" else "device_name"
            val imageId = when {
                !lite -> "device_item"
                findChildByName(host, "circulate_bluetooth_card_image") != null -> "circulate_bluetooth_card_image"
                else -> "circulate_bluetooth_card_iamge" // MiLink 17.1 Lite spelling
            }
            if (findChildByName(host, imageId) !is ImageView) return
            val name = (findChildByName(host, titleId) as? TextView)?.text?.toString()?.trim() ?: return
            attachContext(host.context)
            if (!isOppoEarphoneName(name, context) || resolveAddressForCard(name) == null) return
            applyDetailArtwork(host, name, imageId)
            val info = getObjectField(more, "mListenerInfo")
            val original = getObjectField(info, "mOnClickListener") as? View.OnClickListener ?: return
            if (original is CompactSettings) return
            more.setOnClickListener(CompactSettings(host, titleId, original))
            Log.i(TAG, "MiLink compact headset detail bound")
        }.onFailure { Log.w(TAG, "Compact Bluetooth card unavailable", it) }
    }

    private val feedbackGuard = HookHealth.guard("MiLink.按压反馈")

    private fun hookCardPressFeedback() {
        listOf(
            "com.miui.circulate.world.sticker.blecard.BTSoundCard",
            "com.miui.circulate.world.sticker.blecard.BleView",
        ).forEach { className ->
            runCatching {
                hookAfter(findMethod(className, "onAttachedToWindow")) {
                    val card = instance as? View ?: return@hookAfter
                    card.post {
                        feedbackGuard.run(Unit) { PressFeedback.attachTree(card) }
                    }
                }
                Log.i(TAG, "hooked $className press feedback")
            }.onFailure { Log.w(TAG, "hook $className press feedback skipped", it) }
        }
        runCatching {
            val bleView = findClass("com.miui.circulate.world.sticker.blecard.BleView")
            val bind = bleView.declaredMethods.singleOrNull {
                it.returnType == Void.TYPE && !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                    HyperCompatibility.bleBind(it.name, it.parameterTypes.map { type -> type.name })
            }
                ?.apply { isAccessible = true } ?: return@runCatching
            hookAfter(bind) {
                val card = instance as? View ?: return@hookAfter
                card.post {
                    feedbackGuard.run(Unit) { PressFeedback.attachTree(card) }
                }
            }
        }.onFailure { Log.w(TAG, "hook BleView bind skipped", it) }
    }

    private fun loadArtworkBitmap(ctx: Context, image: EarphonePref): Bitmap? {
        val targetAddress = MiLinkDeviceStore.normalizeMac(image.address) ?: return null
        val path = image.imagePath(PodImageResource.BOX)
            ?: image.imagePath(PodImageResource.LEFT)
            ?: image.imagePath(PodImageResource.RIGHT) ?: return null
        val stamp = MiLinkDeviceStore.buildCardArtworkStamp(targetAddress, path) ?: return null
        synchronized(cardArtworkCache) {
            cardArtworkCache[targetAddress]?.takeIf { it.first == stamp }?.let { return it.second }
        }
        val uri = Uri.parse("content://${PodImagePrefs.AUTHORITY}/${File(path).name}")
        val bitmap = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull() ?: return null
        synchronized(cardArtworkCache) {
            if (cardArtworkCache.size >= 6 && !cardArtworkCache.containsKey(targetAddress)) {
                cardArtworkCache.keys.firstOrNull()?.let { cardArtworkCache.remove(it) }
            }
            cardArtworkCache[targetAddress] = stamp to bitmap
        }
        return bitmap
    }

    private fun hookMxBluetoothRuntime() {
        val classes = listOf(
            "com.xiaomi.mxbluetoothsdk.manager.MxBluetoothManager",
            "com.xiaomi.mxbluetoothsdk.service.MxBluetoothService"
        )
        classes.forEach { className ->
            hookBluetoothDeviceResult(className, "checkIsMiTWS") { 1 }
            hookBluetoothDeviceResult(className, "getDeviceId") { fakeDeviceId() }
            hookBluetoothDeviceResult(className, "getBatteryLevel") { 1 }
            hookBluetoothDeviceResult(className, "getAncState") { device ->
                // 无降噪机型不伪造 ANC 状态
                if (isAncSupported(device)) miLinkAncState(device.address) else null
            }
            hookBluetoothDeviceResult(className, "getDeviceRunInfo") { 0 }
            hookBluetoothDeviceResult(className, "getWearStatus") { "0,0" }
            hookBluetoothDeviceResult(className, "isLeAudio") { false }
            hookAncCommand(className, "openAnc", 2, 1)
            hookAncCommand(className, "closeAnc", 1, 0)
            hookAncCommand(className, "openTransparent", 3, 2)
        }
        classes.forEach { className ->
            hookStringAddressResult(className, "isMiTWS") { true }
            hookStringAddressResult(className, "isSupportAudioSwitch") { address -> miLinkSwitchState(address) }
            hookStringAddressResult(className, "getRingFindState") { false }
            hookStringAddressResult(className, "checkIsThirdPartyHeadset") { false }
            hookStringAddressResult(className, "getRingFindStateForThirdParty") { false }
        }
        hookBluetoothDeviceResult("com.miui.headset.runtime.model.ThirdPartyHeadsetStrategy", "isThirdPartDevice") { false }
        hookBluetoothDeviceResult("com.miui.circulate.api.protocol.bluetooth.BluetoothServiceClient", "isThirdPartDevice") { false }
        hookBluetoothDeviceResult("com.miui.circulate.api.protocol.bluetooth.BluetoothServiceClient", "isMiHeadset") { true }
        hookBluetoothDeviceResult("com.miui.circulate.api.protocol.bluetooth.BluetoothServiceClient", "getDeviceType") { "Headset" }
        spatialAudioHook.hookMxBluetoothRuntime(classes)
    }

    private fun hookHeadsetRuntimeDisplay() {
        hookBluetoothDeviceResult("com.miui.headset.runtime.ProfileContext", "getDeviceId") { fakeDeviceId() }
        hookBluetoothDeviceResult("com.miui.headset.runtime.ProfileContext", "getBatteryLevel") { device ->
            miLinkBatteryLevels(device.address)
        }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getDeviceId") { fakeDeviceId() }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getAncState") { device ->
            if (isAncSupported(device)) miLinkAncState(device.address) else null
        }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getBatteryLevelCache") { device ->
            miLinkBatteryLevels(device.address)
        }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getHeadsetPropertyBlock") { device ->
            batteryPercentForMiLink(device.address)
        }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getFindRingState") { device ->
            miLinkGameModeState(device.address, deviceNameOf(device))
        }
        hookStringAddressResult("com.miui.headset.runtime.AncBatteryController", "getSwitchState") { address ->
            miLinkSwitchState(address)
        }
        hookAncStateBlock()
        spatialAudioHook.hookHeadsetRuntimeDisplay()
        hookHeadsetInfoNoArg("getDeviceId") { fakeDeviceId() }
        hookHeadsetInfoNoArg("component3") { fakeDeviceId() }
        hookHeadsetInfoNoArg("getPowers") { address -> miLinkBatteryLevels(address) }
        hookHeadsetInfoNoArg("component4") { address -> miLinkBatteryLevels(address) }
        hookHeadsetInfoNoArg("getMode") { address ->
            if (isAncSupported(address)) miLinkAncState(address) else null
        }
        hookHeadsetInfoNoArg("component5") { address ->
            if (isAncSupported(address)) miLinkAncState(address) else null
        }
        hookHeadsetInfoNoArg("getSwitchState") { address -> miLinkSwitchState(address) }
        hookHeadsetInfoNoArg("component8") { address -> miLinkSwitchState(address) }
        hookHeadsetInfoNoArg("getFindRingState") { address -> miLinkGameModeState(address) }
        hookHeadsetInfoNoArg("component11") { address -> miLinkGameModeState(address) }
    }

    internal fun hookBluetoothDeviceResult(className: String, methodName: String, result: (BluetoothDevice) -> Any?) {
        runCatching {
            hookAfter(findMethod(className, methodName, BluetoothDevice::class.java)) {
                val device = args[0] as? BluetoothDevice ?: return@hookAfter
                if (!isOppoPod(device)) return@hookAfter
                cacheRuntimeOwner(className, instance)
                captureRuntimeContext(instance)
                result(device)?.let { this.result = it }
                if (className == "com.miui.headset.runtime.AncBatteryController" && methodName == "getHeadsetPropertyBlock") {
                    notifyHeadsetPropertyChanged(instance, device, 4)
                }
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName(BluetoothDevice) skipped", it) }
    }

    internal fun hookStringAddressResult(className: String, methodName: String, result: (String) -> Any?) {
        runCatching {
            hookAfter(findMethod(className, methodName, String::class.java)) {
                val address = args[0] as? String ?: return@hookAfter
                if (!isOppoAddress(address)) return@hookAfter
                result(address)?.let { this.result = it }
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName(String) skipped", it) }
    }

    private fun hookAncCommand(
        className: String,
        methodName: String,
        oppoAnc: Int,
        result: Int,
    ) {
        runCatching {
            hookBefore(HyperCompatibility.exactInstance(findClass(className), methodName, Integer.TYPE, BluetoothDevice::class.java)) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!isOppoPod(device)) return@hookBefore
                cacheRuntimeOwner(className, instance)
                captureRuntimeContext(instance)
                val deviceName = deviceNameOf(device)
                if (!isAncSupported(device.address, deviceName)) {
                    // 无降噪机型拦截指令，不下发 0x0404 也不伪造状态
                    Log.i(TAG, "ANC command $methodName blocked for non-ANC device=${device.address}")
                    this.result = 0
                    return@hookBefore
                }
                Log.i(TAG, "ANC command $methodName from card address=${device.address}")
                store.update(device.address, makeActive = true) { state ->
                    state.copy(
                        anc = oppoAnc,
                        ancDepthHint = if (oppoAnc == 1 || oppoAnc == 3) 0 else state.ancDepthHint,
                        deviceName = deviceName ?: state.deviceName,
                    )
                }
                sendOppoAnc(oppoAnc, device.address)
                sendAncChanged(oppoAnc, device.address)
                refreshAncExtrasIfMatches(device.address)
                this.result = result
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName command skipped", it) }
    }

    private fun hookAncStateBlock() {
        runCatching {
            hookBefore(
                findMethod(
                    "com.miui.headset.runtime.AncBatteryController",
                    "setAncStateBlock",
                    BluetoothDevice::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            ) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                if (!isOppoPod(device)) return@hookBefore
                lastAncBatteryController = instance
                captureRuntimeContext(instance)
                val instanceContext = runCatching { getObjectField(instance, "context") as? Context }.getOrNull()
                if (instanceContext != null) attachContext(instanceContext)
                val deviceName = deviceNameOf(device)
                if (!isAncSupported(device.address, deviceName)) {
                    Log.i(TAG, "setAncStateBlock blocked for non-ANC device=${device.address}")
                    this.result = -1
                    return@hookBefore
                }
                val miLinkMode = args[1] as? Int ?: return@hookBefore
                val oppoAnc = oppoAncFromMiLink(miLinkMode)
                Log.i(TAG, "setAncStateBlock from card address=${device.address} mode=$miLinkMode")
                store.update(device.address, makeActive = true) { state ->
                    state.copy(
                        anc = oppoAnc,
                        ancDepthHint = if (oppoAnc == 1 || oppoAnc == 3) 0 else state.ancDepthHint,
                        deviceName = deviceName ?: state.deviceName,
                    )
                }
                sendOppoAnc(oppoAnc, device.address, instanceContext)
                sendAncChanged(oppoAnc, device.address, instanceContext)
                notifyHeadsetPropertyChanged(instance, device, 8)
                notifyHeadsetPropertyChanged(instance, device, 4)
                refreshAncExtrasIfMatches(device.address)
                this.result = miLinkAncState(device.address)
            }
        }.onFailure { Log.w(TAG, "hook AncBatteryController.setAncStateBlock skipped", it) }
    }

    internal fun hookHeadsetInfoNoArg(methodName: String, result: (String?) -> Any?) {
        runCatching {
            hookAfter(findMethodByParamCount("com.miui.headset.api.HeadsetInfo", methodName, 0)) {
                val address = targetHeadsetInfoAddress(instance) ?: return@hookAfter
                result(address)?.let { this.result = it }
            }
        }.onFailure { Log.w(TAG, "hook HeadsetInfo.$methodName skipped", it) }
    }

    private fun registerStatusReceiver(ctx: Context?) {
        if (ctx == null || receiverRegistered) return
        attachContext(ctx)
        val filter = IntentFilter().apply {
            addAction(OppoPodsAction.ACTION_PODS_CONNECTED)
            addAction(OppoPodsAction.ACTION_PODS_DISCONNECTED)
            addAction(OppoPodsAction.ACTION_PODS_BATTERY_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_ANC_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_CONTROL_FAILURE)
            addAction(OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED)
            addAction(OppoPodsAction.ACTION_PODS_TIER1_STATE_CHANGED)
            addAction(OppoPodsAction.ACTION_CONFIG_CHANGED)
        }
        context?.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val incomingIntent = intent ?: return
                if (incomingIntent.action == OppoPodsAction.ACTION_PODS_CONTROL_FAILURE &&
                    sentFromPackage != "com.android.bluetooth"
                ) return
                val incomingAddress = MiLinkDeviceStore.normalizeMac(incomingIntent.getStringExtra("address"))
                val targetAddress = incomingAddress
                val incomingProductId = incomingIntent.getStringExtra("product_id")?.takeIf { it.isNotBlank() }
                val incomingDeviceName = incomingIntent.getStringExtra("device_name")?.takeIf { it.isNotBlank() }

                if (targetAddress != null && incomingIntent.action != OppoPodsAction.ACTION_PODS_DISCONNECTED) {
                    knownOppoAddresses.add(targetAddress)
                    if (incomingIntent.action != OppoPodsAction.ACTION_PODS_CONNECTED &&
                        (incomingProductId != null || incomingDeviceName != null)
                    ) {
                        store.update(targetAddress) { state ->
                            state.copy(
                                productId = incomingProductId ?: state.productId,
                                deviceName = incomingDeviceName ?: state.deviceName,
                            )
                        }
                    }
                }

                when (incomingIntent.action) {
                    OppoPodsAction.ACTION_CONFIG_CHANGED -> {
                        refreshConfig()
                        currentCardAddress?.let { address ->
                            notifyHeadsetPropertyChanged(lastAncBatteryController, bluetoothDeviceForAddress(address), 10)
                        }
                        refreshAncExtras()
                    }
                    OppoPodsAction.ACTION_PODS_CONNECTED -> {
                        if (targetAddress != null) {
                            store.markConnected(targetAddress, incomingDeviceName, incomingProductId)
                            refreshAncExtrasIfMatches(targetAddress)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_DISCONNECTED -> {
                        val disconnectAddress = incomingAddress
                        if (disconnectAddress != null) {
                            store.markDisconnected(disconnectAddress)
                            refreshAncExtrasIfMatches(disconnectAddress)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_BATTERY_CHANGED -> {
                        val battery = incomingIntent.batteryStatusFromExtras() ?: incomingIntent.parcelableStatus()
                        if (targetAddress != null && battery != null) {
                            store.update(targetAddress) { it.withBattery(battery) }
                            refreshAncExtrasIfMatches(targetAddress)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_ANC_CHANGED -> {
                        if (targetAddress != null && incomingIntent.hasExtra("status")) {
                            val status = incomingIntent.getIntExtra("status", 1)
                            store.update(targetAddress) { state ->
                                state.copy(
                                    anc = status,
                                    ancDepthHint = when {
                                        status in 5..8 -> status
                                        status == 1 || status == 3 -> 0
                                        else -> state.ancDepthHint
                                    },
                                )
                            }
                            refreshAncExtrasIfMatches(targetAddress)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_GAME_MODE_CHANGED -> {
                        if (targetAddress != null && incomingIntent.hasExtra("enabled")) {
                            val enabled = incomingIntent.getBooleanExtra("enabled", false)
                            store.update(targetAddress) { it.copy(gameMode = enabled) }
                            if (matchesCurrentCard(targetAddress)) {
                                notifyHeadsetPropertyChanged(lastAncBatteryController, bluetoothDeviceForAddress(targetAddress), 10)
                                refreshAncExtras()
                            }
                        }
                    }
                    OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED -> {
                        if (targetAddress != null && incomingIntent.hasExtra("mode")) {
                            val mode = incomingIntent.getIntExtra("mode", ConfigManager.SPATIAL_AUDIO_OFF)
                                .coerceIn(ConfigManager.SPATIAL_AUDIO_OFF, ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING)
                            store.update(targetAddress) { it.copy(spatialAudioMode = mode) }
                            refreshAncExtrasIfMatches(targetAddress)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_CONTROL_FAILURE -> {
                        val messageId = incomingIntent.spatialHiResMessage() ?: return
                        if (targetAddress == null || !matchesCurrentCard(targetAddress)) return
                        bluetoothDeviceForAddress(targetAddress)?.let { device ->
                            notifySpatialUiChanged(lastAncBatteryController, device, currentSpatialAudioModeFor(targetAddress))
                        }
                        val hostContext = context ?: ctx
                        val message = runCatching {
                            hostContext.createPackageContext(BuildConfig.APPLICATION_ID, 0).getString(messageId)
                        }.getOrNull() ?: return
                        android.widget.Toast.makeText(hostContext, message, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    OppoPodsAction.ACTION_PODS_TRANSPARENCY_VOCAL_ENHANCEMENT_CHANGED -> {
                        if (targetAddress != null && incomingIntent.hasExtra("enabled")) {
                            val enabled = incomingIntent.getBooleanExtra("enabled", false)
                            store.update(targetAddress) { it.copy(transparencyVocal = enabled) }
                            refreshAncExtrasIfMatches(targetAddress)
                        }
                    }
                    OppoPodsAction.ACTION_PODS_TIER1_STATE_CHANGED -> {
                        val json = incomingIntent.getStringExtra(OppoPodsAction.EXTRA_TIER1_STATE_JSON)
                        val tier1State = json?.let {
                            runCatching { Json.decodeFromString(Tier1FeatureState.serializer(), it) }.getOrNull()
                        }
                        if (targetAddress != null && tier1State != null) {
                            // A pending start is still stoppable. Never set it optimistically on click.
                            val canStop = tier1State.findDeviceRinging || tier1State.findDeviceStarting
                            val wind = tier1State.linkAudio.switches[LinkAudio.WIND]
                            val current = store.stateFor(targetAddress)
                            if (canStop != (current?.findRinging == true) || current?.windReduction != wind) {
                                store.update(targetAddress) { it.copy(findRinging = canStop, windReduction = wind) }
                                refreshAncExtrasIfMatches(targetAddress)
                            }
                        }
                    }
                }
            }
        }, filter, Context.RECEIVER_EXPORTED)
        receiverRegistered = true
        // 保持隐式广播：com.milink.service 不可向 com.android.bluetooth 使用 setPackage()
        context?.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_UI_INIT).apply {
            putExtra(OppoPodsAction.EXTRA_MILINK_SNAPSHOT, true)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
    }

    private fun matchesCurrentCard(address: String?): Boolean {
        val cardAddress = currentCardAddress ?: return false
        return MiLinkDeviceStore.matchesTargetAddress(cardAddress, address)
    }

    private fun refreshAncExtrasIfMatches(address: String?) {
        if (matchesCurrentCard(address)) {
            refreshAncExtras()
        }
    }

    internal fun isOppoPod(device: BluetoothDevice): Boolean {
        val address = MiLinkDeviceStore.normalizeMac(runCatching { device.address }.getOrNull())
        val name = deviceNameOf(device)
        val matched = isOppoEarphoneName(name, context)
        if (matched && address != null) {
            knownOppoAddresses.add(address)
            store.update(address) { state ->
                state.copy(deviceName = name?.takeIf { it.isNotBlank() } ?: state.deviceName)
            }
            if (store.getActiveAddress() == null) {
                store.setActiveAddress(address)
            }
            return true
        }
        return address != null && isOppoAddress(address)
    }

    internal fun isOppoAddress(address: String): Boolean {
        val normalized = MiLinkDeviceStore.normalizeMac(address) ?: return false
        if (normalized in knownOppoAddresses || store.stateFor(normalized) != null) return true
        val adapter = bluetoothAdapter()
        val device = runCatching { adapter?.getRemoteDevice(normalized) }.getOrNull() ?: return false
        val name = deviceNameOf(device) ?: return false
        if (!isOppoEarphoneName(name, context)) return false
        knownOppoAddresses.add(normalized)
        store.update(normalized) { state -> state.copy(deviceName = name) }
        return true
    }

    internal fun deviceNameOf(device: BluetoothDevice?): String? {
        if (device == null) return null
        return runCatching { device.name?.takeIf { it.isNotBlank() } ?: device.alias?.takeIf { it.isNotBlank() } }
            .getOrNull()
    }

    internal fun ancBatteryModelDevice(model: Any?): BluetoothDevice? =
        runCatching { callMethod(model, "getBluetoothDevice") as? BluetoothDevice }.getOrNull()

    private fun targetHeadsetInfoAddress(info: Any?): String? {
        if (info == null) return null
        listOf("getAddress", "component1").forEach { method ->
            val address = runCatching { callMethod(info, method) as? String }.getOrNull()
            if (address != null && isOppoAddress(address)) {
                return MiLinkDeviceStore.normalizeMac(address)
            }
        }
        return null
    }

    private fun miLinkAncState(address: String?): Int {
        val anc = store.stateFor(address)?.anc ?: 1
        return when (anc) {
            2, 4, 5, 6, 7, 8 -> 1
            3 -> 2
            else -> 0
        }
    }

    private fun oppoAncFromMiLink(mode: Int): Int = when (mode) {
        1 -> 2
        2 -> 3
        else -> 1
    }

    private fun miLinkBatteryLevels(address: String?): List<Int> {
        val battery = store.stateFor(address)?.toBatteryParams() ?: BatteryParams()
        val left = batteryValue(battery.left)
        val right = batteryValue(battery.right)
        val box = batteryValue(battery.case)
        return listOf(
            box,
            left,
            right,
            chargingValue(battery.case),
            chargingValue(battery.left),
            chargingValue(battery.right),
        )
    }

    private fun batteryPercentForMiLink(address: String?): Int {
        val battery = store.stateFor(address)?.toBatteryParams() ?: BatteryParams()
        val values = listOfNotNull(battery.left, battery.right)
            .filter { it.isConnected }
            .map { it.battery.coerceIn(0, 100) }
        return values.minOrNull() ?: 0
    }

    private fun batteryValue(params: PodParams?): Int {
        if (params?.isConnected != true) return -1
        return params.battery.coerceIn(0, 100)
    }

    private fun chargingValue(params: PodParams?): Int =
        if (params?.isConnected == true && params.isCharging) 1 else 0

    // ------------------------------------------------------------------------
    // 从 com.milink.service 发往 com.android.bluetooth 的隐式广播（绝不可调用 setPackage("com.android.bluetooth")）
    // ------------------------------------------------------------------------

    private fun sendOppoAnc(mode: Int, address: String?, fallbackContext: Context? = null) {
        val ctx = fallbackContext ?: context ?: run {
            Log.w(TAG, "sendOppoAnc skipped: context is null mode=$mode")
            return
        }
        Intent(OppoPodsAction.ACTION_ANC_SELECT).apply {
            MiLinkDeviceStore.normalizeMac(address)?.let { putExtra("address", it) }
            putExtra("status", mode)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            ctx.sendBroadcast(this)
        }
    }

    private fun toggleFindDevice(address: String) {
        val state = store.stateFor(address)
        val stop = state?.findRinging == true
        if (!stop && !panelCapabilities(address, currentCardName).tier1.findDeviceSupported) return
        val ctx = context ?: return
        if (state?.connected != true) {
            android.widget.Toast.makeText(ctx, "耳机未连接", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        // The controller applies the wear and call checks and reports start/stop results.
        ctx.sendPodControl(Intent(OppoPodsAction.ACTION_TIER1_FIND_DEVICE_SET).apply {
            putExtra("address", address)
            putExtra(OppoPodsAction.EXTRA_FIND_DEVICE_RINGING, !stop)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
    }

    private fun sendTransparencyVocal(enabled: Boolean, address: String?, fallbackContext: Context? = null) {
        val ctx = fallbackContext ?: context ?: return
        Intent(OppoPodsAction.ACTION_TRANSPARENCY_VOCAL_ENHANCEMENT_SET).apply {
            MiLinkDeviceStore.normalizeMac(address)?.let { putExtra("address", it) }
            putExtra("enabled", enabled)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            ctx.sendBroadcast(this)
        }
    }

    private fun sendAncChanged(mode: Int, address: String?, fallbackContext: Context? = null) {
        val ctx = fallbackContext ?: context ?: return
        val mac = MiLinkDeviceStore.normalizeMac(address)
        listOf(BuildConfig.APPLICATION_ID, "com.milink.service", "com.android.settings").forEach { targetPackage ->
            ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_ANC_CHANGED).apply {
                mac?.let { putExtra("address", it) }
                putExtra("status", mode)
                setPackage(targetPackage)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
    }

    private fun sendOppoGameMode(enabled: Boolean, address: String?, fallbackContext: Context? = null) {
        val ctx = fallbackContext ?: context ?: return
        ctx.sendPodControl(Intent(OppoPodsAction.ACTION_GAME_MODE_SET).apply {
            MiLinkDeviceStore.normalizeMac(address)?.let { putExtra("address", it) }
            putExtra("enabled", enabled)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        })
    }

    internal fun sendOppoSpatialAudio(mode: Int, address: String?, fallbackContext: Context? = null) {
        val ctx = fallbackContext ?: context ?: run {
            Log.w(TAG, "sendOppoSpatialAudio skipped: context is null mode=$mode")
            return
        }
        val normalized = normalizeSpatialMode(mode, address)
        Intent(OppoPodsAction.ACTION_SPATIAL_AUDIO_SET).apply {
            MiLinkDeviceStore.normalizeMac(address)?.let { putExtra("address", it) }
            putExtra("mode", normalized)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            ctx.sendPodControl(this)
        }
    }

    internal fun sendSpatialChanged(mode: Int, address: String?, fallbackContext: Context? = null) {
        val ctx = fallbackContext ?: context ?: return
        val mac = MiLinkDeviceStore.normalizeMac(address)
        val normalizedMode = normalizeSpatialMode(mode, mac)
        listOf(BuildConfig.APPLICATION_ID, "com.milink.service", "com.android.settings").forEach { targetPackage ->
            ctx.sendBroadcast(Intent(OppoPodsAction.ACTION_PODS_SPATIAL_AUDIO_CHANGED).apply {
                mac?.let { putExtra("address", it) }
                putExtra("mode", normalizedMode)
                setPackage(targetPackage)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            })
        }
    }

    internal fun currentSpatialAudioModeFor(address: String?, deviceName: String? = null): Int {
        val raw = store.stateFor(address)?.spatialAudioMode ?: ConfigManager.SPATIAL_AUDIO_OFF
        return normalizeSpatialMode(raw, address, deviceName)
    }

    internal fun normalizeSpatialMode(mode: Int, address: String?, deviceName: String? = null): Int =
        MiLinkDeviceStore.clampSpatialMode(mode, panelCapabilities(address, deviceName))

    internal fun miLinkSpatialMode(address: String?, deviceName: String? = null): Int {
        if (!spatialAudioPanelEnabled(address, deviceName)) return -1
        val caps = panelCapabilities(address, deviceName)
        return when (currentAudioEffectState(address, deviceName)) {
            ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING ->
                if (MiLinkDeviceStore.miLinkDeviceSpatialType(caps, true) == 1) 11 else 9
            ConfigManager.SPATIAL_AUDIO_FIXED -> 1
            else -> 0
        }
    }

    internal fun oppoSpatialFromMiLink(mode: Int): Int = when (mode) {
        9, 11 -> ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING
        1 -> ConfigManager.SPATIAL_AUDIO_FIXED
        else -> ConfigManager.SPATIAL_AUDIO_OFF
    }

    internal fun miLinkSpatialModeFromMode(mode: Int, address: String? = null, deviceName: String? = null): Int {
        val normalized = normalizeSpatialMode(mode, address, deviceName)
        val caps = panelCapabilities(address, deviceName)
        return when (normalized) {
            ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING ->
                if (MiLinkDeviceStore.miLinkDeviceSpatialType(caps, true) == 1) 11 else 9
            ConfigManager.SPATIAL_AUDIO_FIXED -> 1
            ConfigManager.SPATIAL_AUDIO_OFF -> 0
            else -> -1
        }
    }

    internal fun miLinkAudioEffectState(address: String?, deviceName: String? = null): Int =
        currentAudioEffectState(address, deviceName)

    internal fun miLinkDeviceSpatialType(address: String?, deviceName: String? = null): Int =
        MiLinkDeviceStore.miLinkDeviceSpatialType(
            panelCapabilities(address, deviceName),
            spatialAudioPanelEnabled(address, deviceName),
        )

    internal fun miLinkSwitchState(address: String?, deviceName: String? = null): Int =
        if (spatialAudioPanelEnabled(address, deviceName)) 1 else 0

    internal fun updateSpatialAudioMode(address: String?, mode: Int, deviceName: String? = null) {
        val normalized = normalizeSpatialMode(mode, address, deviceName)
        store.update(address, makeActive = true) { state ->
            state.copy(
                spatialAudioMode = normalized,
                deviceName = deviceName?.takeIf { it.isNotBlank() } ?: state.deviceName,
            )
        }
    }

    private fun currentAudioEffectState(address: String?, deviceName: String? = null): Int =
        if (spatialAudioPanelEnabled(address, deviceName)) {
            currentSpatialAudioModeFor(address, deviceName)
        } else {
            -1
        }

    internal fun spatialAudioPanelEnabled(address: String? = currentCardAddress, deviceName: String? = null): Boolean {
        return MiLinkDeviceStore.spatialPanelEnabled(
            panelCapabilities(address, deviceName),
            ConfigManager.milinkCardFeatures(),
        )
    }

    private fun gameModePanelEnabled(address: String? = currentCardAddress, deviceName: String? = null): Boolean {
        return ConfigManager.MILINK_CARD_GAME_MODE in ConfigManager.milinkCardFeatures() &&
            panelCapabilities(address, deviceName).gameModeSupported
    }

    private fun miLinkGameModeState(address: String?, deviceName: String? = null): Int {
        if (!gameModePanelEnabled(address, deviceName)) return -1
        // Keep the stock ring controller idle. Reporting 103 makes MiLink send
        // a stop command on dismissal, even when the user only opened settings.
        // The game row draws its own checked state from the per-device snapshot.
        return 0
    }

    private fun hookGameModeCard() {
        runCatching {
            hookBefore(
                findMethod(
                    "com.miui.headset.runtime.AncBatteryController",
                    "setFindRing",
                    BluetoothDevice::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            ) {
                val device = args[0] as? BluetoothDevice ?: return@hookBefore
                val deviceName = deviceNameOf(device)
                if (!isOppoPod(device)) return@hookBefore
                if (!gameModePanelEnabled(device.address, deviceName)) {
                    this.result = 0
                    return@hookBefore
                }
                lastAncBatteryController = instance
                captureRuntimeContext(instance)
                val enabled = (args[1] as? Int ?: 0) != 0
                store.update(device.address, makeActive = true) { state ->
                    state.copy(gameMode = enabled, deviceName = deviceName ?: state.deviceName)
                }
                sendOppoGameMode(enabled, device.address)
                notifyHeadsetPropertyChanged(instance, device, 10)
                this.result = 100
            }
        }.onFailure { Log.w(TAG, "hook AncBatteryController.setFindRing game mode skipped", it) }

        val synergyViewClass = listOf(
            "com.miui.circulate.world.sticker.ui.SynergyView",
            "com.miui.circulate.world.sticker.p067ui.SynergyView",
        ).firstNotNullOfOrNull { runCatching { findClass(it) }.getOrNull() } ?: return
        runCatching {
            hookBefore(synergyViewClass.getDeclaredMethod("setTitle", Int::class.javaPrimitiveType!!).apply { isAccessible = true }) {
                val view = instance as? View ?: return@hookBefore
                val resId = args[0] as? Int ?: return@hookBefore
                val cardName = findCardOppoName(view.rootView) ?: return@hookBefore
                val cardAddress = resolveAddressForCard(cardName) ?: return@hookBefore
                if (viewResourceName(view, view.id) != "mi_audio_ringing_view" ||
                    !gameModePanelEnabled(cardAddress, cardName)
                ) return@hookBefore
                val sourceName = viewResourceName(view, resId)
                if (sourceName != "circulate_headset_control_audio_find_earphone" &&
                    sourceName != "circulate_headset_control_audio_stop_find_earphone"
                ) return@hookBefore
                val gameMode = store.stateFor(cardAddress)?.gameMode == true
                setSynergyTitle(view, GAME_TITLE)
                // The native binder applies the checked background after setTitle.
                setSynergySubtitle(view, gameMode)
                setSynergyIcon(view, loadGameModeIcon(view))
                this.result = null
            }
        }.onFailure { Log.w(TAG, "hook SynergyView.setTitle game mode skipped", it) }
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        runCatching { context?.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()
            ?: runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()

    private fun bluetoothDeviceForAddress(address: String?): BluetoothDevice? {
        val mac = MiLinkDeviceStore.normalizeMac(address) ?: return null
        return runCatching { bluetoothAdapter()?.getRemoteDevice(mac) }.getOrNull()
    }

    private fun viewResourceName(view: View, id: Int): String? {
        if (id == View.NO_ID) return null
        return runCatching { view.resources.getResourceEntryName(id) }.getOrNull()
    }

    private fun setSynergyTitle(view: View, title: CharSequence) {
        val method = view.javaClass.methods.firstOrNull {
            it.name == "setTitle" && it.parameterTypes.contentEquals(arrayOf(CharSequence::class.java))
        }
        if (method != null) {
            runCatching { method.invoke(view, title) }
            return
        }
        synergyTitle(view)?.text = title
    }

    private const val GAME_TITLE = "游戏模式"

    private fun synergyTitle(view: View): TextView? =
        (findChildByName(view, "item_tv") ?: findChildByName(view, "item_title")) as? TextView

    // The stock listener captures the original find-ring state until the card is reopened.
    // Use the latest confirmed value, just like the legacy detail. Never guess a target.
    private class GameModeClick(val original: View.OnClickListener) : View.OnClickListener {
        override fun onClick(view: View) {
            if (synergyTitle(view)?.text?.toString() != GAME_TITLE) {
                original.onClick(view)
                return
            }
            val host = generateSequence(view) { it.parent as? View }.firstOrNull(::isHeadsetsControl) ?: return
            val name = findCardOppoName(host) ?: return
            val address = resolveAddressForCard(name) ?: return
            if (!matchesCurrentCard(address) || !gameModePanelEnabled(address, name)) return
            val latest = store.stateFor(address)?.takeIf { it.connected } ?: return
            sendOppoGameMode(!latest.gameMode, address, view.context)
        }
    }

    private fun bindGameModeClick(view: View) {
        if (!view.hasOnClickListeners()) return
        val listener = runCatching {
            getObjectField(getObjectField(view, "mListenerInfo"), "mOnClickListener")
        }.getOrNull() as? View.OnClickListener ?: return
        if (listener !is GameModeClick) view.setOnClickListener(GameModeClick(listener))
    }

    private fun syncGameModeRow(view: View, title: TextView, enabled: Boolean) {
        // MiLink 18.2 updates the original ring icon without rebinding the title.
        // Use its own checked state so the background and title agree.
        if (view.isActivated != enabled) {
            runCatching {
                val setter = view.javaClass.methods.firstOrNull {
                    it.name == "setState" && it.parameterTypes.singleOrNull()?.isEnum == true
                } ?: return@runCatching
                val name = if (enabled) "SUCCESS" else "NORMAL"
                val state = setter.parameterTypes.single().enumConstants?.firstOrNull {
                    (it as? Enum<*>)?.name == name
                } ?: return@runCatching
                setter.invoke(view, state)
            }.onFailure { Log.w(TAG, "MiLink game mode appearance skipped", it) }
        }
        setSynergySubtitle(view, enabled, title.currentTextColor)
        setSynergyIcon(view, loadGameModeIcon(view))
    }

    private fun setSynergySubtitle(view: View, enabled: Boolean, titleColor: Int? = null) {
        val text = if (enabled) "已开启" else "已关闭"
        val rgb = titleColor ?: if (enabled) 0x000000 else 0xFFFFFF
        val tint = 0xD9000000.toInt() or (rgb and 0xFFFFFF)
        (findChildByName(view, "item_subtitle") as? TextView)?.apply {
            // Scope the tint to our status so a recycled MiLink view keeps its own text colors.
            this.text = SpannableString(text).apply {
                setSpan(ForegroundColorSpan(tint), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            visibility = View.VISIBLE
        }
    }

    private fun setSynergyIcon(view: View, drawable: Drawable?) {
        drawable ?: return
        (findChildByName(view, "item_icon") as? ImageView)?.setImageDrawable(drawable)
    }

    private fun findChildByName(view: View, name: String): View? {
        val packageName = runCatching { view.resources.getResourcePackageName(view.id) }
            .getOrDefault(view.context.packageName)
        val id = view.resources.getIdentifier(name, "id", packageName)
        return id.takeIf { it != 0 }?.let(view::findViewById)
    }

    private fun loadGameModeIcon(view: View): Drawable? {
        gameModeIcon?.let { return it }
        return runCatching {
            val moduleCtx = view.context.createPackageContext(
                BuildConfig.APPLICATION_ID,
                Context.CONTEXT_IGNORE_SECURITY,
            )
            HookResourceResolver.getDrawable(moduleCtx, "ic_game_mode", R.drawable.ic_game_mode)
                ?.also { gameModeIcon = it }
        }.getOrNull()
    }

    /**
     * 严禁跨进程调用 RfcommController.currentStatusSnapshot()：完全基于本地按 MAC 持久化的
     * `productId` 与 `deviceName`，结合 DeviceModelRegistry / detectDeviceCapabilities 解析能力。
     */
    private fun panelCapabilities(address: String?, deviceName: String? = null): DeviceCapabilities {
        val mac = MiLinkDeviceStore.normalizeMac(address)
        val state = mac?.let { store.stateFor(it) }?.takeIf {
            deviceName.isNullOrBlank() || it.deviceName.isNullOrBlank() || it.deviceName.equals(deviceName, true)
        }
        val resolvedName = deviceName?.takeIf { it.isNotBlank() }
            ?: state?.deviceName?.takeIf { it.isNotBlank() }
            ?: mac?.let { m -> bluetoothDeviceForAddress(m)?.let(::deviceNameOf) }
            ?: ""
        val resolvedProductId = state?.productId?.takeIf { it.isNotBlank() }
        return detectDeviceCapabilities(
            context = context,
            deviceName = resolvedName,
            productId = resolvedProductId,
        )
    }

    private fun isAncSupported(device: BluetoothDevice): Boolean =
        isAncSupported(device.address, deviceNameOf(device))

    private fun isAncSupported(address: String?, deviceName: String? = null): Boolean =
        panelCapabilities(address, deviceName).ancSupported

    internal fun cacheRuntimeOwner(className: String, owner: Any?) {
        when (className) {
            "com.miui.headset.runtime.AncBatteryController" -> lastAncBatteryController = owner
            "com.miui.headset.runtime.ProfileContext" -> lastProfileContext = owner
        }
    }

    internal fun captureRuntimeContext(owner: Any?) {
        val ownerContext = runCatching { getObjectField(owner, "context") as? Context }.getOrNull()
            ?: runCatching { getObjectField(lastProfileContext, "context") as? Context }.getOrNull()
            ?: runCatching { getObjectField(lastAncBatteryController, "context") as? Context }.getOrNull()
            ?: return
        attachContext(ownerContext)
    }

    internal fun notifySpatialUiChanged(owner: Any?, device: BluetoothDevice, mode: Int) {
        val deviceName = deviceNameOf(device)
        val normalized = normalizeSpatialMode(mode, device.address, deviceName)
        val spatialMode = miLinkSpatialModeFromMode(normalized, device.address, deviceName)
        syncSpatialModel(owner, device, spatialMode)
        syncSpatialModel(lastAncBatteryController, device, spatialMode)
        listOf(owner, lastAncBatteryController, lastProfileContext).distinctBy { it?.javaClass?.name }.forEach { target ->
            notifyHeadsetPropertyChanged(target, device, 9)
            notifyHeadsetPropertyChanged(target, device, 4)
            notifyProfileAudioEffectListeners(target, normalized)
        }
    }

    private fun syncSpatialModel(owner: Any?, device: BluetoothDevice, spatialMode: Int) {
        val model = runCatching { getObjectField(owner, "ancBatteryModel") }.getOrNull() ?: return
        val modelDevice = ancBatteryModelDevice(model) ?: return
        if (!isOppoPod(modelDevice)) return
        if (!MiLinkDeviceStore.matchesTargetAddress(modelDevice.address, device.address)) return
        runCatching { setObjectField(model, "spatialState", spatialMode) }
        runCatching {
            setObjectField(
                model,
                "deviceSpatialType",
                miLinkDeviceSpatialType(device.address, deviceNameOf(device)),
            )
        }
    }

    private fun notifyProfileAudioEffectListeners(owner: Any?, audioEffectState: Int) {
        runCatching {
            val listener = getObjectField(owner, "audioEffectListener")
            callMethod(listener, "invoke", audioEffectState)
        }
    }

    private fun notifyHeadsetPropertyChanged(controller: Any?, device: BluetoothDevice?, updateType: Int) {
        if (controller == null || device == null) return
        val listener = runCatching { getObjectField(controller, "headsetPropertyChangeListener") }.getOrNull() ?: return
        runCatching {
            callMethod(listener, "invoke", device, updateType)
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.parcelableStatus(): BatteryParams? {
        return runCatching { getParcelableExtra("status", BatteryParams::class.java) }.getOrNull()
            ?: runCatching { getParcelableExtra<BatteryParams>("status") }.getOrNull()
    }

    private fun Intent.batteryStatusFromExtras(): BatteryParams? {
        if (!hasExtra("left_connected") && !hasExtra("right_connected") && !hasExtra("case_connected")) return null
        return BatteryParams(
            left = PodParams(
                getIntExtra("left_battery", 0),
                getBooleanExtra("left_charging", false),
                getBooleanExtra("left_connected", false),
                0
            ),
            right = PodParams(
                getIntExtra("right_battery", 0),
                getBooleanExtra("right_charging", false),
                getBooleanExtra("right_connected", false),
                0
            ),
            case = PodParams(
                getIntExtra("case_battery", 0),
                getBooleanExtra("case_charging", false),
                getBooleanExtra("case_connected", false),
                0
            )
        )
    }
}
