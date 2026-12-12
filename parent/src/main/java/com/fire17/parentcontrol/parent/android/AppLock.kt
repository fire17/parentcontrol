package com.fire17.parentcontrol.parent.android

import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import com.fire17.parentcontrol.parent.logic.LockPolicy

/**
 * App lock with the platform's own prompt (android.hardware.biometrics, no AndroidX library):
 * fingerprint/face OR the phone's PIN/pattern/password. Shown when the app opens and before any
 * change ([LockPolicy] decides when). Needs USE_BIOMETRIC.
 *
 * If the phone has no screen lock at all there is nothing to check against: [isAvailable] is false
 * and the UI says plainly that the app cannot be locked on this phone (it does not block the parent).
 */
class AppLock(private val context: Context, val policy: LockPolicy = LockPolicy()) {

    /**
     * True while the system prompt is up. The PIN/pattern screen is its own activity and stops
     * ours; the activity must not treat that as "left the app" and re-lock (an endless loop).
     */
    @Volatile var isPrompting: Boolean = false
        private set

    fun isAvailable(): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    /**
     * Shows the system prompt. Exactly one of [onOk] / [onFail] is called, on the main thread.
     * [onFail] gets a message the system already localized (or null), for display only.
     */
    fun prompt(title: String, subtitle: String, onOk: () -> Unit, onFail: (CharSequence?) -> Unit) {
        if (!isAvailable()) {
            // Never a silent skip: the UI shows the "this phone has no lock" warning first and
            // calls [continueWithoutLock] only when the parent taps to continue.
            onFail(null)
            return
        }
        val b = BiometricPrompt.Builder(context).setTitle(title).setSubtitle(subtitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            b.setDeviceCredentialAllowed(true)
        }
        val executor = context.mainExecutor
        isPrompting = true
        b.build().authenticate(CancellationSignal(), executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                isPrompting = false
                policy.onAuthenticated(System.currentTimeMillis())
                onOk()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                isPrompting = false
                onFail(errString)
            }
            // onAuthenticationFailed (one wrong finger) is not final: the prompt stays open.
        })
    }

    /** The phone has no screen lock and the parent read the warning and chose to continue. */
    fun continueWithoutLock() {
        policy.onAuthenticated(System.currentTimeMillis())
    }

    /**
     * Runs [action] after a fresh unlock if the grace period passed; else at once. On a phone
     * with no screen lock there is nothing to check: the parent already accepted that at open.
     */
    fun guard(title: String, subtitle: String, onFail: (CharSequence?) -> Unit, action: () -> Unit) {
        when {
            !policy.needsAuthForChange(System.currentTimeMillis()) -> action()
            !isAvailable() && !policy.isLocked -> action()
            else -> prompt(title, subtitle, action, onFail)
        }
    }
}
