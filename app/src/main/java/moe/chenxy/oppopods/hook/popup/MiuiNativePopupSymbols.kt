package moe.chenxy.oppopods.hook.popup

import android.app.Activity
import android.content.Context
import android.content.ServiceConnection
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal class NativePopupBatteryLayout private constructor(
    val renderMethod: Method,
) {
    @Volatile
    private var cachedIds: Map<String, Int>? = null

    fun apply(root: View, showCase: Boolean): Boolean {
        val ids = resolveIds(root)
        var changed = false
        ids.forEach { (name, id) ->
            val view = root.findViewById<View>(id)
                ?: error("Native battery container unavailable: $name")
            val visible = when (name) {
                ID_SINGLE -> false
                ID_EARS -> true
                else -> showCase
            }
            val targetVisibility = if (visible) View.VISIBLE else View.GONE
            if (view.visibility != targetVisibility) {
                changed = true
                view.visibility = targetVisibility
            }
        }
        return changed
    }

    private fun resolveIds(root: View): Map<String, Int> {
        cachedIds?.let { return it }
        val resources = root.resources
        val packages = linkedSetOf(
            "com.xiaomi.bluetooth.peripheral",
            "com.xiaomi.bluetooth.sample.preloadedFeature",
            root.context.packageName,
            "com.xiaomi.bluetooth",
        )
        val resolved = ALL_CONTAINERS.associateWith { entryName ->
            val id = packages.firstNotNullOfOrNull { pkg ->
                resources.getIdentifier(entryName, "id", pkg).takeIf { it != 0 }
            } ?: error("Native FastConnect view id unavailable: $entryName")
            require(resources.getResourceTypeName(id) == "id")
            require(resources.getResourceEntryName(id) == entryName)
            id
        }
        cachedIds = resolved
        return resolved
    }

    companion object {
        private const val ID_IMAGE_BOX = "imageViewBoxLayout"
        private const val ID_TEXT_BOX = "textViewBoxBattery"
        private const val ID_SINGLE = "textViewHeadsetBatterySingle"
        private const val ID_EARS = "textViewHeadsetBattery"
        private val ALL_CONTAINERS = listOf(ID_IMAGE_BOX, ID_TEXT_BOX, ID_SINGLE, ID_EARS)

        fun findViewByEntryName(root: View, entryName: String): View? {
            val resources = root.resources
            val packages = linkedSetOf(
                "com.xiaomi.bluetooth.peripheral",
                "com.xiaomi.bluetooth.sample.preloadedFeature",
                root.context.packageName,
                "com.xiaomi.bluetooth",
            )
            val id = packages.firstNotNullOfOrNull { pkg ->
                resources.getIdentifier(entryName, "id", pkg).takeIf { it != 0 }
            } ?: return null
            return root.findViewById(id)
        }

        fun resolve(controller: Class<*>, @Suppress("UNUSED_PARAMETER") loader: ClassLoader): NativePopupBatteryLayout {
            val renderMethod = controller
                .getDeclaredMethod("setConnectSuccessLayoutDetail", View::class.java)
                .apply { isAccessible = true }
            require(renderMethod.returnType == Void.TYPE)
            return NativePopupBatteryLayout(renderMethod)
        }
    }
}

internal class NativeHomeScreenScene private constructor(private val homeMethod: Method) {
    fun isOnHomeOrCoverScreen(context: Context): Boolean = homeMethod.invoke(null, context) as Boolean

    companion object {
        fun resolve(loader: ClassLoader): NativeHomeScreenScene {
            val checkerClass = Class.forName(
                "${MiuiNativePopupSymbols.PREFIX}.airpods.HomeScreenChecker",
                false,
                loader,
            )
            val method = try {
                checkerClass.getDeclaredMethod("isOnHomeOrCoverScreen", Context::class.java)
            } catch (_: NoSuchMethodException) {
                checkerClass.getDeclaredMethod("isOnHomeScreen", Context::class.java)
            }
            require(Modifier.isStatic(method.modifiers) && method.returnType == Boolean::class.javaPrimitiveType)
            method.isAccessible = true
            return NativeHomeScreenScene(method)
        }
    }
}

/**
 * Resolved reflection contract for HyperOS `preloadedFeature` AirPods half-screen dialog.
 * Validation runs without initializing host protocols or services.
 */
internal class MiuiNativePopupSymbols private constructor(private val loader: ClassLoader) {
    private fun loadType(name: String): Class<*> = Class.forName(name, false, loader)

    val controllerClass: Class<*> = loadType(CONTROLLER_CLASS)
    val serviceClass: Class<*> = loadType("com.android.bluetooth.ble.app.IFastConnectService")
    val callbackClass: Class<*> = loadType("com.android.bluetooth.ble.app.IFastConnectClientCallBack")
    val activityCreate: Method = controllerClass.declaredMethodCompat("onActivityCreate")
    val activityDestroy: Method = controllerClass.declaredMethodCompat("onActivityDestroy")
    val contentReady: Method = controllerClass.declaredMethodCompat("setConnectDeviceDialog", Int::class.javaPrimitiveType!!)
    val getAirPodsState: Method = controllerClass.declaredMethodCompat("getAirPodsState", String::class.java)
    val buildPodsStatus: Method = loadType("$PREFIX.airpods.AirPodsInfo")
        .declaredMethodCompat("buildPodsStatus", String::class.java)
    val loadDynamicPicture: Method = controllerClass.declaredMethodCompat("loadDynamicPicture", String::class.java)
    val initParameter: Method = controllerClass.declaredMethodCompat("initParameter")
    val setConnectSuccessLayout: Method = controllerClass.declaredMethodCompat("setConnectSuccessLayout", View::class.java)
    val batteryLayout: NativePopupBatteryLayout = NativePopupBatteryLayout.resolve(controllerClass, loader)
    val resourceInit: Method = loadType("$PREFIX.MiuiFastConnectResource").declaredMethodCompat(
        "initParameter",
        String::class.java,
        String::class.java,
        Boolean::class.javaPrimitiveType!!,
        *Array(10) { Int::class.javaPrimitiveType!! },
        Boolean::class.javaPrimitiveType!!,
        Boolean::class.javaPrimitiveType!!,
    )
    val resourceClass: Class<*> = resourceInit.declaringClass
    val animResourceClass: Class<*>? = runCatching { loadType("$PREFIX.AnimationDrawableResource") }.getOrNull()
    val setAlphaAnimationState: Method = resourceClass.declaredMethodCompat(
        "setAlphaAnimationState",
        Int::class.javaPrimitiveType!!,
        ViewGroup::class.java,
    )
    val dynamicResourceFlag: Field = loadType("$PREFIX.Constants")
        .getDeclaredField("ENABLE_DYNAMIC_RESOURCE")
        .apply { isAccessible = true }

    val activityContextField: Field = controllerClass.declaredFieldCompat("mActivityContext", Activity::class.java)
    val serviceConnectionField: Field = controllerClass.declaredFieldCompat("mFastConnectServiceConnection", ServiceConnection::class.java)
    val airPodsInfoField: Field = controllerClass.declaredFieldCompat("mAirPodsInfo", buildPodsStatus.returnType)
    val headsetIconsField: Field = controllerClass.declaredFieldCompat("mHeadsetIconDrawable", Array<Drawable>::class.java)
    val boxIconField: Field = controllerClass.declaredFieldCompat("mHeadsetBoxIconDrawable", Drawable::class.java)
    val localResourceField: Field = controllerClass.declaredFieldCompat("mLocalResource", resourceClass)
    val cloudRecordField: Field = controllerClass.declaredFieldCompat("mCloudResRecord")
    val contentViewField: Field = controllerClass.declaredFieldCompat("mView", View::class.java)
    val canRunSuccessAnimationField: Field = controllerClass.declaredFieldCompat("mCanRunSuccessAnimation", Boolean::class.javaPrimitiveType)
    val hasRunSuccessAnimationField: Field = controllerClass.declaredFieldCompat("mHasRunSuccessAnimation", Boolean::class.javaPrimitiveType)
    // HyperOS 4.0.5.0 起将 mAnimationConnectSuccess* 拆入 AnimationDrawableResource 子类，优先从子类查找并兼容回退父类
    val animConnectSuccessField: Field? =
        animResourceClass?.findDeclaredFieldCompat("mAnimationConnectSuccess", AnimationDrawable::class.java)
            ?: resourceClass.findDeclaredFieldCompat("mAnimationConnectSuccess", AnimationDrawable::class.java)
    val animConnectSuccessLockField: Field? =
        animResourceClass?.findDeclaredFieldCompat("mAnimationConnectSuccessLock")
            ?: resourceClass.findDeclaredFieldCompat("mAnimationConnectSuccessLock")
    val isExsitTwoAnimationField: Field = resourceClass.declaredFieldCompat("mIsExsitTwoAnimation", Boolean::class.javaPrimitiveType)
    val alphaAnimationStateField: Field = resourceClass.declaredFieldCompat("mAlphaAnimationState", Int::class.javaPrimitiveType)

    val closeDialogCallbackMethod: Method = callbackClass.getMethod("closeDialogForAirPods", String::class.java)
    val updateBatteryCallbackMethod: Method = callbackClass.getMethod(
        "deviceBatteryStateUpdate",
        String::class.java,
        Boolean::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
    )

    init {
        require(android.app.Dialog::class.java.isAssignableFrom(
            loadType(ACTIVITY_CLASS).declaredFieldCompat("mPairingAlert").type
        ))
        controllerClass.declaredMethodCompat("goToSuitableDialog", Int::class.javaPrimitiveType!!)
        controllerClass.declaredFieldCompat("mFastConnectClientCallBack", callbackClass)
        val recordType = cloudRecordField.type
        require(recordType.declaredFieldCompat("mLayout").type == Int::class.javaPrimitiveType)
        require(recordType.declaredFieldCompat("mTwsHeadset").type == Boolean::class.javaPrimitiveType)
        require(recordType.declaredFieldCompat("mAllowSync").type == Boolean::class.javaPrimitiveType)
        require(recordType.declaredFieldCompat("mDeviceName").type == String::class.java)
        recordType.declaredFieldCompat("mRecordDocument")
        require(getAirPodsState.returnType == Array<String>::class.java)
        require(initParameter.returnType == Boolean::class.javaPrimitiveType)
        require(loadDynamicPicture.returnType == Boolean::class.javaPrimitiveType)
        require(setConnectSuccessLayout.returnType == Boolean::class.javaPrimitiveType)
        serviceClass.getMethod("registerForAirPods", callbackClass)
        serviceClass.getMethod("unregisterForAirPods", callbackClass)
        require(serviceClass.getMethod("getDeviceConnectStateForAirPods", String::class.java)
            .returnType == Int::class.javaPrimitiveType)
        serviceClass.getMethod("notifyActivityIsFrontForAirPods", Boolean::class.javaPrimitiveType)
    }

    companion object {
        const val PREFIX = "com.android.bluetooth.ble.app.fastconnect"
        const val ACTIVITY_CLASS = "$PREFIX.MiuiFastConnectActivity"
        const val SERVICE_CLASS = "$PREFIX.MiuiFastConnectService"
        const val CONTROLLER_CLASS = "$PREFIX.airpods.MiuiAirPodsFastConnectController"

        fun resolve(loader: ClassLoader): Result<MiuiNativePopupSymbols> =
            runCatching { MiuiNativePopupSymbols(loader) }
    }
}

private fun Class<*>.declaredMethodCompat(name: String, vararg paramTypes: Class<*>): Method {
    var current: Class<*>? = this
    while (current != null) {
        val method = runCatching { current.getDeclaredMethod(name, *paramTypes) }.getOrNull()
        if (method != null) return method.apply { isAccessible = true }
        current = current.superclass
    }
    throw NoSuchMethodException("${this.name}.$name")
}

private fun Class<*>.findDeclaredFieldCompat(name: String, expectedType: Class<*>? = null): Field? {
    var current: Class<*>? = this
    while (current != null) {
        val field = runCatching { current.getDeclaredField(name) }.getOrNull()
        if (field != null) {
            field.isAccessible = true
            if (expectedType != null) {
                require(expectedType.isAssignableFrom(field.type)) {
                    "Field ${this.name}.$name type ${field.type.name} is not ${expectedType.name}"
                }
            }
            return field
        }
        current = current.superclass
    }
    return null
}

private fun Class<*>.declaredFieldCompat(name: String, expectedType: Class<*>? = null): Field =
    findDeclaredFieldCompat(name, expectedType) ?: throw NoSuchFieldException("${this.name}.$name")
