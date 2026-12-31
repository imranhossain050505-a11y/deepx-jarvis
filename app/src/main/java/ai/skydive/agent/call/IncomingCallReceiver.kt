package ai.skydive.agent.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

/**
 * Listens for Android PHONE_STATE transitions (RINGING -> OFFHOOK -> IDLE) so Jarvis can
 * auto-answer incoming calls and talk to the caller on the owner's behalf.
 */
class IncomingCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        JarvisPhoneCallAssistant.onPhoneStateChanged(context.applicationContext, state, number)
    }
}
