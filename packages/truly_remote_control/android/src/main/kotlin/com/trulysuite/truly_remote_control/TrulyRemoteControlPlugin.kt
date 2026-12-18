package com.trulysuite.truly_remote_control

import android.content.Intent
import android.provider.Settings
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel

/**
 * Remote control of this phone's shared screen on a Truly call
 * (truly_remote_control, the user asked 2026-10-25), All In One's channel
 * for [RemoteControlService]:
 *
 *   trulysuite/remote_control
 *     enabled()                -> whether the service is on
 *     openSettings()           -> Android's Accessibility page
 *     cursor({x, y, visible})  -> the pointer (fractions of the screen)
 *     tap({x, y, long})
 *     down / move / up({x, y}) -> a drag
 *     swipe({x, y, dx, dy})    -> a scroll
 *     global({action})         -> back, home, recents
 *     release()                -> pointer away, a drag ended
 *     disable()                -> the service turns itself off
 *
 * Every call but the first two answers false while the service is off.
 *
 * Since 2026-10-26 (the user asked: "remote control - create a separate
 * app just for remote control") only Truly Suite Remote Control depends on
 * this package, and uses the channel for its own screen (on or off, the
 * way to Accessibility settings, Turn off); Truly One sends the gestures
 * through [RemoteControlBridge] instead, which shares [perform].
 */
class TrulyRemoteControlPlugin : FlutterPlugin {
    private var channel: MethodChannel? = null

    override fun onAttachedToEngine(engine: FlutterPlugin.FlutterPluginBinding) {
        val context = engine.applicationContext
        channel = MethodChannel(engine.binaryMessenger, "trulysuite/remote_control").apply {
            setMethodCallHandler { call, result ->
                val service = RemoteControlService.instance
                when (call.method) {
                    "enabled" -> result.success(service != null)
                    "openSettings" -> {
                        try {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            result.success(true)
                        } catch (e: Exception) {
                            result.success(false)
                        }
                    }
                    // Truly Suite Remote Control's Turn off (the user asked,
                    // 2026-10-26): the service turns itself off, no trip
                    // to Accessibility settings.
                    "disable" -> {
                        service?.disableSelf()
                        result.success(service != null)
                    }
                    else -> {
                        if (service == null) {
                            result.success(false)
                            return@setMethodCallHandler
                        }
                        val done = service.perform(
                            call.method,
                            num = { k -> call.argument<Number>(k)?.toDouble() },
                            flag = { k -> call.argument<Boolean>(k) },
                            text = { k -> call.argument<String>(k) },
                        )
                        if (done) result.success(true) else result.notImplemented()
                    }
                }
            }
        }
    }

    override fun onDetachedFromEngine(engine: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
    }
}
