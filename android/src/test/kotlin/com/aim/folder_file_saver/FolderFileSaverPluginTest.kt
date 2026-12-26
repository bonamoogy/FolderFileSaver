package com.aim.folder_file_saver

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlin.test.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito

/*
 * Unit tests for the Kotlin side of the plugin. Run them from `example/android/` with
 * `./gradlew :folder_file_saver:testDebugUnitTest` after building the example app once.
 */
internal class FolderFileSaverPluginTest {
    @Test
    fun onMethodCall_getPlatformVersion_returnsExpectedValue() {
        val plugin = FolderFileSaverPlugin()

        val call = MethodCall("getPlatformVersion", null)
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)
        plugin.onMethodCall(call, mockResult)

        Mockito.verify(mockResult).success("Android " + android.os.Build.VERSION.RELEASE)
    }

    @Test
    fun onMethodCall_unknownMethod_isNotImplemented() {
        val plugin = FolderFileSaverPlugin()
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)

        plugin.onMethodCall(MethodCall("doesNotExist", null), mockResult)

        Mockito.verify(mockResult).notImplemented()
    }

    @Test
    fun onMethodCall_missingArgument_returnsError() {
        val plugin = FolderFileSaverPlugin()
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)

        plugin.onMethodCall(MethodCall("saveFromUrl", emptyMap<String, Any>()), mockResult)

        Mockito.verify(mockResult).error(eq("INVALID_ARGUMENT"), anyString(), any())
    }

    @Test
    fun onMethodCall_resizeWithoutSize_returnsError() {
        val plugin = FolderFileSaverPlugin()
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)

        plugin.onMethodCall(
            MethodCall("saveResizedImage", mapOf("imagePath" to "/tmp/a.png", "width" to 0)),
            mockResult,
        )

        Mockito.verify(mockResult).error(eq("INVALID_ARGUMENT"), anyString(), any())
    }

    /** A plugin on Android 9 without storage permission, attached to an activity. */
    private fun pluginWaitingForPermission(result: MethodChannel.Result): FolderFileSaverPlugin {
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.checkSelfPermission(anyString())).thenReturn(PackageManager.PERMISSION_DENIED)
        val engine = Mockito.mock(FlutterPlugin.FlutterPluginBinding::class.java)
        Mockito.`when`(engine.applicationContext).thenReturn(context)
        Mockito.`when`(engine.binaryMessenger).thenReturn(Mockito.mock(BinaryMessenger::class.java))

        return FolderFileSaverPlugin().apply {
            sdkInt = 28
            onAttachedToEngine(engine)
            onAttachedToActivity(activityBinding())
            onMethodCall(MethodCall("saveFile", mapOf("filePath" to "/tmp/a.png")), result)
        }
    }

    private fun activityBinding(): ActivityPluginBinding {
        val binding = Mockito.mock(ActivityPluginBinding::class.java)
        Mockito.`when`(binding.activity).thenReturn(Mockito.mock(Activity::class.java))
        return binding
    }

    @Test
    fun closingTheActivityAnswersAnOpenPermissionRequest() {
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)
        val plugin = pluginWaitingForPermission(mockResult)
        Mockito.verifyNoInteractions(mockResult)

        plugin.onDetachedFromActivity()

        Mockito.verify(mockResult).error(eq("PERMISSION_DENIED"), anyString(), any())
    }

    @Test
    fun rotatingTheActivityKeepsWaitingForThePermission() {
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)
        val plugin = pluginWaitingForPermission(mockResult)

        plugin.onDetachedFromActivityForConfigChanges()
        plugin.onReattachedToActivityForConfigChanges(activityBinding())

        Mockito.verifyNoInteractions(mockResult)
    }
}
