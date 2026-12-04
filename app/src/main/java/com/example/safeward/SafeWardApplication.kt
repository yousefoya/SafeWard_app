package com.example.safeward

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.view.KeyEvent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.Window
import com.example.safeward.network.SessionManager

class SafeWardApplication : Application(), Application.ActivityLifecycleCallbacks {

    private val handler = Handler(Looper.getMainLooper())
    private var resumedActivity: Activity? = null
    private val timeoutCheck = Runnable { checkTimeout() }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityResumed(activity: Activity) {
        if (isAuthenticationActivity(activity)) return

        val sessionManager = SessionManager(activity)
        val session = sessionManager.current()
        if (session == null) {
            redirectToLogin(activity)
            return
        }

        resumedActivity = activity
        if (activity.window.callback !is SessionTrackingWindowCallback) {
            activity.window.callback = SessionTrackingWindowCallback(activity.window.callback)
        }
        scheduleTimeout(session.expiresAt)
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumedActivity === activity) resumedActivity = null
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (resumedActivity === activity) resumedActivity = null
    }

    private fun scheduleTimeout(expiresAt: Long) {
        handler.removeCallbacks(timeoutCheck)
        handler.postDelayed(timeoutCheck, (expiresAt - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    private fun checkTimeout() {
        val activity = resumedActivity
        val session = SessionManager(this).current()
        if (session != null) {
            scheduleTimeout(session.expiresAt)
        } else if (activity != null && !activity.isFinishing) {
            redirectToLogin(activity)
        }
    }

    private fun recordInteraction() {
        val session = SessionManager(this).recordActivity() ?: return
        scheduleTimeout(session.expiresAt)
    }

    private fun redirectToLogin(activity: Activity) {
        resumedActivity = null
        handler.removeCallbacks(timeoutCheck)
        activity.startActivity(
            Intent(activity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        activity.finish()
    }

    private fun isAuthenticationActivity(activity: Activity): Boolean =
        activity is MainActivity || activity is TwoFactorActivity

    private inner class SessionTrackingWindowCallback(
        private val delegate: Window.Callback
    ) : Window.Callback by delegate {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) recordInteraction()
            return delegate.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) recordInteraction()
            return delegate.dispatchKeyEvent(event)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
