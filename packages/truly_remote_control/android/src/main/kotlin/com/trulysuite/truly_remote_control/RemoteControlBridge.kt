package com.trulysuite.truly_remote_control

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.util.Log

/**
 * How Truly One drives this phone's [RemoteControlService] from another app
 * (the user asked, 2026-10-26: "remote control - create a separate app just
 * for remote control"): the Accessibility service lives only in Truly Suite
 * Remote Control (com.trulysuite.remotecontrol), so Google Play weighs its
 * Accessibility use there alone, while the Truly call, its screen share and
 * the Allow stay in Truly One. Truly One binds this service
 * (truly_remote_control_link) and sends it the allowed person's pointer and
 * gestures, the same calls as TrulyRemoteControlPlugin's channel:
 *
 *   what = [MSG_ENABLED], replyTo set -> a reply with arg1 1 (the service is
 *          on in Accessibility settings) or 0; -1 when the caller is refused
 *   what = [MSG_INVOKE], data {method, x, y, visible, long, dx, dy, action}
 *          -> [perform]; no reply
 *
 * Exported, so another app can bind it, and safe that way: it takes orders
 * only from an app signed with this app's own key (our apps share one), the
 * caller checked on every message ([Message.sendingUid], Android 5.1 and
 * later). It does nothing while the Accessibility service is off, and the
 * pointer goes as soon as Truly One lets go of it.
 */
class RemoteControlBridge : Service() {
    companion object {
        const val MSG_ENABLED = 1
        const val MSG_INVOKE = 2
        private const val TAG = "RemoteControlBridge"
    }

    private val handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (!trusted(msg.sendingUid)) {
                Log.w(TAG, "refused uid ${msg.sendingUid}: not signed with our key")
                reply(msg, -1)
                return
            }
            when (msg.what) {
                MSG_ENABLED -> reply(msg, if (RemoteControlService.instance != null) 1 else 0)
                MSG_INVOKE -> {
                    val service = RemoteControlService.instance ?: return
                    val data: Bundle = msg.data
                    val method = data.getString("method") ?: return
                    service.perform(
                        method,
                        num = { k -> if (data.containsKey(k)) data.getDouble(k) else null },
                        flag = { k -> if (data.containsKey(k)) data.getBoolean(k) else null },
                        text = { k -> data.getString(k) },
                    )
                }
            }
        }
    }

    private val messenger = Messenger(handler)

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    /** Truly One let go (the call ended, or it was closed): no pointer left. */
    override fun onUnbind(intent: Intent?): Boolean {
        RemoteControlService.instance?.hideCursor()
        return false
    }

    /** This app itself, or one of ours: signed with the same key. */
    private fun trusted(uid: Int): Boolean {
        if (uid < 0) return false
        if (uid == Process.myUid()) return true
        return packageManager.checkSignatures(uid, Process.myUid()) ==
            PackageManager.SIGNATURE_MATCH
    }

    private fun reply(msg: Message, value: Int) {
        val to = msg.replyTo ?: return
        try {
            to.send(Message.obtain(null, msg.what, value, 0))
        } catch (e: RemoteException) {
            // The asker has gone.
        }
    }
}
