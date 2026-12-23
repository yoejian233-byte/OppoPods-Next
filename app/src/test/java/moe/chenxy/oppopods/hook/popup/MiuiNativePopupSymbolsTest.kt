package moe.chenxy.oppopods.hook.popup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import javax.tools.ToolProvider

/**
 * 验证 [MiuiNativePopupSymbols] 对 HyperOS 新旧资源类层次的兼容解析。
 */
class MiuiNativePopupSymbolsTest {

    @Test
    fun `resolves split AnimationDrawableResource fields on HyperOS 4_0_5_0`() {
        val loader = compileStubClassLoader(
            resourceFieldsOnBase = false,
            includeAnimationSubclass = true,
        )
        loader.use { cl ->
            val result = MiuiNativePopupSymbols.resolve(cl)
            assertTrue("HyperOS 4.0.5.0 分离类层次应解析成功: ${result.exceptionOrNull()}", result.isSuccess)
            val symbols = result.getOrThrow()

            assertNotNull(symbols.animResourceClass)
            assertEquals(
                "${MiuiNativePopupSymbols.PREFIX}.AnimationDrawableResource",
                symbols.animResourceClass!!.name,
            )
            assertNotNull(symbols.animConnectSuccessField)
            assertNotNull(symbols.animConnectSuccessLockField)
            assertEquals(symbols.animResourceClass, symbols.animConnectSuccessField!!.declaringClass)
            assertEquals(symbols.animResourceClass, symbols.animConnectSuccessLockField!!.declaringClass)

            // 验证字段 declaringClass.isInstance 能正确区分 AnimationDrawableResource 与 FreeMapResource
            val animInstance = symbols.animResourceClass.getDeclaredConstructor().newInstance()
            val freeMapInstance = Class.forName(
                "${MiuiNativePopupSymbols.PREFIX}.FreeMapResource",
                true,
                cl,
            ).getDeclaredConstructor().newInstance()
            assertTrue(symbols.animConnectSuccessField.declaringClass.isInstance(animInstance))
            assertFalse(symbols.animConnectSuccessField.declaringClass.isInstance(freeMapInstance))
        }
    }

    @Test
    fun `falls back to MiuiFastConnectResource fields on legacy HyperOS`() {
        val loader = compileStubClassLoader(
            resourceFieldsOnBase = true,
            includeAnimationSubclass = false,
        )
        loader.use { cl ->
            val result = MiuiNativePopupSymbols.resolve(cl)
            assertTrue("旧版 HyperOS 单一类层次应解析成功: ${result.exceptionOrNull()}", result.isSuccess)
            val symbols = result.getOrThrow()

            assertNull(symbols.animResourceClass)
            assertNotNull(symbols.animConnectSuccessField)
            assertNotNull(symbols.animConnectSuccessLockField)
            assertEquals(symbols.resourceClass, symbols.animConnectSuccessField!!.declaringClass)
            assertEquals(symbols.resourceClass, symbols.animConnectSuccessLockField!!.declaringClass)
        }
    }

    @Test
    fun `survives when neither resource class declares animation fields`() {
        val loader = compileStubClassLoader(
            resourceFieldsOnBase = false,
            includeAnimationSubclass = false,
        )
        loader.use { cl ->
            val result = MiuiNativePopupSymbols.resolve(cl)
            assertTrue("缺少可选动画字段时不应导致整个符号解析崩溃: ${result.exceptionOrNull()}", result.isSuccess)
            val symbols = result.getOrThrow()

            assertNull(symbols.animResourceClass)
            assertNull(symbols.animConnectSuccessField)
            assertNull(symbols.animConnectSuccessLockField)
        }
    }

    private fun compileStubClassLoader(
        resourceFieldsOnBase: Boolean,
        includeAnimationSubclass: Boolean,
    ): URLClassLoader {
        val compiler = ToolProvider.getSystemJavaCompiler()
            ?: error("当前测试 JVM 缺少 javac 编译器")
        val tempDir = Files.createTempDirectory("miui_popup_symbols_test").toFile()
        val srcDir = File(tempDir, "src")
        val outDir = File(tempDir, "out").apply { mkdirs() }

        val baseAnimFields = if (resourceFieldsOnBase) {
            """
            public android.graphics.drawable.AnimationDrawable mAnimationConnectSuccess;
            public Object mAnimationConnectSuccessLock = new Object();
            """.trimIndent()
        } else {
            ""
        }

        val sources = linkedMapOf(
            "com/android/bluetooth/ble/app/IFastConnectClientCallBack.java" to """
                package com.android.bluetooth.ble.app;
                public interface IFastConnectClientCallBack {
                    void closeDialogForAirPods(String address);
                    void deviceBatteryStateUpdate(String address, boolean connected, int mask, int left, int right, int box);
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/IFastConnectService.java" to """
                package com.android.bluetooth.ble.app;
                public interface IFastConnectService {
                    void registerForAirPods(IFastConnectClientCallBack callback);
                    void unregisterForAirPods(IFastConnectClientCallBack callback);
                    int getDeviceConnectStateForAirPods(String address);
                    void notifyActivityIsFrontForAirPods(boolean front);
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/fastconnect/Constants.java" to """
                package com.android.bluetooth.ble.app.fastconnect;
                public class Constants {
                    public static boolean ENABLE_DYNAMIC_RESOURCE = false;
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/fastconnect/CloudRecord.java" to """
                package com.android.bluetooth.ble.app.fastconnect;
                public class CloudRecord {
                    public int mLayout;
                    public boolean mTwsHeadset;
                    public boolean mAllowSync;
                    public String mDeviceName;
                    public Object mRecordDocument;
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/fastconnect/MiuiFastConnectActivity.java" to """
                package com.android.bluetooth.ble.app.fastconnect;
                public class MiuiFastConnectActivity {
                    public android.app.Dialog mPairingAlert;
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/fastconnect/MiuiFastConnectResource.java" to """
                package com.android.bluetooth.ble.app.fastconnect;
                public class MiuiFastConnectResource {
                    public boolean mIsExsitTwoAnimation;
                    public int mAlphaAnimationState;
                    $baseAnimFields
                    public void initParameter(
                        String a, String b, boolean c,
                        int i0, int i1, int i2, int i3, int i4,
                        int i5, int i6, int i7, int i8, int i9,
                        boolean d, boolean e
                    ) {}
                    public void setAlphaAnimationState(int state, android.view.ViewGroup group) {}
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/fastconnect/FreeMapResource.java" to """
                package com.android.bluetooth.ble.app.fastconnect;
                public class FreeMapResource extends MiuiFastConnectResource {
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/fastconnect/airpods/AirPodsInfo.java" to """
                package com.android.bluetooth.ble.app.fastconnect.airpods;
                public class AirPodsInfo {
                    public static AirPodsInfo buildPodsStatus(String address) { return null; }
                }
            """.trimIndent(),
            "com/android/bluetooth/ble/app/fastconnect/airpods/MiuiAirPodsFastConnectController.java" to """
                package com.android.bluetooth.ble.app.fastconnect.airpods;
                import android.app.Activity;
                import android.content.ServiceConnection;
                import android.graphics.drawable.Drawable;
                import android.view.View;
                import com.android.bluetooth.ble.app.IFastConnectClientCallBack;
                import com.android.bluetooth.ble.app.fastconnect.CloudRecord;
                import com.android.bluetooth.ble.app.fastconnect.MiuiFastConnectResource;
                public class MiuiAirPodsFastConnectController {
                    public Activity mActivityContext;
                    public ServiceConnection mFastConnectServiceConnection;
                    public AirPodsInfo mAirPodsInfo;
                    public Drawable[] mHeadsetIconDrawable;
                    public Drawable mHeadsetBoxIconDrawable;
                    public MiuiFastConnectResource mLocalResource;
                    public CloudRecord mCloudResRecord;
                    public View mView;
                    public boolean mCanRunSuccessAnimation;
                    public boolean mHasRunSuccessAnimation;
                    public IFastConnectClientCallBack mFastConnectClientCallBack;
                    public void onActivityCreate() {}
                    public void onActivityDestroy() {}
                    public void setConnectDeviceDialog(int type) {}
                    public String[] getAirPodsState(String addr) { return new String[0]; }
                    public boolean loadDynamicPicture(String addr) { return true; }
                    public boolean initParameter() { return true; }
                    public boolean setConnectSuccessLayout(View view) { return true; }
                    public void setConnectSuccessLayoutDetail(View view) {}
                    public void goToSuitableDialog(int type) {}
                }
            """.trimIndent(),
        )

        if (includeAnimationSubclass) {
            sources["com/android/bluetooth/ble/app/fastconnect/AnimationDrawableResource.java"] = """
                package com.android.bluetooth.ble.app.fastconnect;
                public class AnimationDrawableResource extends MiuiFastConnectResource {
                    public android.graphics.drawable.AnimationDrawable mAnimationConnectSuccess;
                    public Object mAnimationConnectSuccessLock = new Object();
                }
            """.trimIndent()
        }

        val javaFiles = sources.map { (relPath, content) ->
            File(srcDir, relPath).apply {
                parentFile?.mkdirs()
                writeText(content)
            }
        }
        val classpath = System.getProperty("java.class.path").orEmpty()
        val args = listOf(
            "-classpath", classpath,
            "-d", outDir.absolutePath,
        ) + javaFiles.map { it.absolutePath }
        val exitCode = compiler.run(null, null, null, *args.toTypedArray())
        check(exitCode == 0) { "编译桩类失败 exitCode=$exitCode" }

        return object : URLClassLoader(arrayOf(outDir.toURI().toURL()), this::class.java.classLoader) {
            override fun close() {
                super.close()
                tempDir.deleteRecursively()
            }
        }
    }
}
