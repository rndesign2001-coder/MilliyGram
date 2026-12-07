package org.milliygram.review

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.google.android.play.core.review.ReviewManagerFactory
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.browser.Browser
import org.telegram.messenger.voip.VoIPService
import org.telegram.ui.ChatActivity
import org.telegram.ui.LaunchActivity
import org.telegram.ui.PaymentFormActivity

/**
 * MilliyGram: asks for a Google Play rating with Play's own in-app review card, right after the user has finished
 * using one of MilliyGram's features ([Feature]) for the fifth time. Rules: [ReviewRules].
 *
 *  - [used] with `askNow = true`: the result is instant (a chat locked), the card may come up right there;
 *  - [used] with `askNow = false` + [askPending] when the screen closes: the result is something the user reads
 *    (edit history, deleted messages, dictated text), so the card waits until they are done with it.
 *
 * Google's rules, all followed: no question before the card, no button that triggers it, the card is drawn by Play
 * and never dismissed by the app. Only on a copy installed from Google Play; the APK from GitHub never asks.
 * Off switch: Settings → MilliyGram → "Play'da baho so'rash" ([KEY]).
 */
object AppReview {

    enum class Feature(val id: String) {
        EDIT_HISTORY("edit_history"),
        DELETED_MESSAGES("deleted_messages"),
        VOICE_TYPING("voice_typing"),
        CHAT_LOCK("chat_lock"),
        DOWNLOADS("downloads"),
    }

    const val KEY = "mg_review_ask"
    const val PLAY_PACKAGE = "uz.milliygram.app"

    private const val PREFS = "milliygram_review"
    private const val PLAY_INSTALLER = "com.android.vending"

    private val context: Context get() = ApplicationLoader.applicationContext

    private var versionCode = 0

    private val rules: ReviewRules by lazy {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val store = object : ReviewRules.Store {
            override fun getInt(key: String, def: Int) = prefs.getInt(key, def)
            override fun getLong(key: String, def: Long) = prefs.getLong(key, def)
            override fun putInt(key: String, value: Int) { prefs.edit().putInt(key, value).apply() }
            override fun putLong(key: String, value: Long) { prefs.edit().putLong(key, value).apply() }
        }
        var installTime = System.currentTimeMillis()
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            installTime = info.firstInstallTime
            @Suppress("DEPRECATION")
            versionCode = info.versionCode
        } catch (e: Exception) {
            FileLog.e(e)
        }
        ReviewRules(store, { System.currentTimeMillis() }, installTime, versionCode)
    }

    @Volatile private var pending: Feature? = null
    @Volatile private var requesting = false

    @JvmStatic
    fun isEnabled(): Boolean = org.telegram.messenger.MgConfig.getBool(KEY, true)

    @JvmStatic
    fun setEnabled(enabled: Boolean) {
        org.telegram.messenger.MgConfig.setBool(KEY, enabled)
        if (!enabled) pending = null
    }

    /** One successful use of [feature], from any thread. */
    @JvmStatic
    @JvmOverloads
    fun used(feature: Feature, askNow: Boolean = true) {
        AndroidUtilities.runOnUIThread {
            try {
                val count = rules.recordUse(feature.id)
                if (askNow) {
                    tryAsk(feature)
                } else if (count >= ReviewRules.USES_TO_ASK) {
                    pending = feature
                }
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
    }

    /** The screen an `askNow = false` feature was used on has closed: ask now if one of [features] is waiting. */
    @JvmStatic
    fun askPending(vararg features: Feature) {
        val feature = pending ?: return
        if (feature !in features) return
        pending = null
        // a moment later: the closing animation is over and the previous screen is back in front
        AndroidUtilities.runOnUIThread({ tryAsk(feature) }, 600)
    }

    private fun tryAsk(feature: Feature) {
        if (requesting || !isEnabled()) return
        val block = rules.block(feature.id)
        if (block != ReviewRules.Block.NONE) {
            FileLog.d("AppReview: not asking for ${feature.id}: $block")
            return
        }
        val activity = LaunchActivity.instance
        val why = badMoment(activity)
        if (why != null) {
            FileLog.d("AppReview: not asking for ${feature.id}: $why")
            return
        }
        request(activity!!, feature)
    }

    /** Why the card must not come up right now, or null when it may. */
    private fun badMoment(activity: LaunchActivity?): String? {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return "no activity"
        if (ApplicationLoader.mainInterfacePaused) return "app in background"
        if (!isPlayInstall()) return "not installed from Google Play"
        if (SharedConfig.passcodeHash.isNotEmpty() && SharedConfig.appLocked) return "passcode screen"
        if (VoIPService.getSharedInstance() != null) return "call in progress"
        val fragment = LaunchActivity.getLastFragment()
        if (fragment is PaymentFormActivity) return "payment in progress"
        if (fragment is ChatActivity && fragment.chatActivityEnterView?.isRecordingAudioVideo == true) return "recording"
        return null
    }

    private fun request(activity: LaunchActivity, feature: Feature) {
        requesting = true
        FileLog.d("AppReview: requesting the review card for ${feature.id}")
        try {
            val manager = ReviewManagerFactory.create(activity)
            manager.requestReviewFlow().addOnCompleteListener { task ->
                if (!task.isSuccessful) {
                    requesting = false
                    FileLog.e("AppReview: requestReviewFlow failed", task.exception)
                    return@addOnCompleteListener
                }
                val current = LaunchActivity.instance
                if (current == null || current.isFinishing || current.isDestroyed) {
                    requesting = false
                    return@addOnCompleteListener
                }
                // counted only once the card is really handed to Play
                rules.markAsked()
                manager.launchReviewFlow(current, task.result).addOnCompleteListener {
                    requesting = false
                }
            }
        } catch (e: Throwable) {
            requesting = false
            FileLog.e(e)
        }
    }

    /** Whether this copy came from Google Play, the only place the review card exists. */
    @JvmStatic
    fun isPlayInstall(): Boolean = try {
        val pm = context.packageManager
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(context.packageName)
        }
        PLAY_INSTALLER == installer
    } catch (e: Throwable) {
        false
    }

    /** Settings row "MilliyGram'ni baholash": opens the Play page (a tap by the user, not the card). */
    @JvmStatic
    fun openStorePage(context: Context) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PLAY_PACKAGE"))
                .setPackage(PLAY_INSTALLER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        } catch (e: Throwable) {
            Browser.openUrl(context, "https://play.google.com/store/apps/details?id=$PLAY_PACKAGE")
        }
    }
}
