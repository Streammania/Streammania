package app.embertv

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * A reminder to show as a notification when Streammania isn't on screen: a programme about to start,
 * or a game about to kick off. Times are epoch seconds.
 */
data class Alert(
    val profile: String,
    val key: String,
    val title: String,
    val text: String,
    val at: Long,
    /** No use after this (the programme's over). */
    val until: Long,
    // A programme: its channel, to go straight to.
    val streamId: Int = 0,
    val categoryId: String = "",
    val num: Int = 0,
    val channelName: String = "",
    val channelIcon: String = "",
    // A game, and its two teams.
    val matchId: String = "",
    val homeId: String = "",
    val awayId: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("p", profile).put("k", key).put("t", title).put("x", text).put("at", at).put("until", until)
        .put("sid", streamId).put("cat", categoryId).put("num", num).put("name", channelName).put("icon", channelIcon)
        .put("mid", matchId).put("home", homeId).put("away", awayId)

    companion object {
        fun of(o: JSONObject) = Alert(
            o.optString("p"), o.optString("k"), o.optString("t"), o.optString("x"), o.optLong("at"), o.optLong("until"),
            o.optInt("sid"), o.optString("cat"), o.optInt("num"), o.optString("name"), o.optString("icon"),
            o.optString("mid"), o.optString("home"), o.optString("away"),
        )
    }
}

/**
 * Reminders that work while the app is closed. The alerts to come are kept in a small list of their
 * own, and Android is asked to wake us for the soonest one; showing it asks for the next. While
 * Streammania is on screen its own pop-ups do the job, so nothing is shown here. It all happens on
 * the device.
 */
object Alerts {
    const val EXTRA = "app.embertv.alert"
    private const val CHANNEL = "reminders"
    private const val STORE = "alerts"
    private const val LIST = "list"

    /** How long a reminder stays over a TV's picture, in or out of the app. */
    const val POPUP_MS = 30_000L

    /** Whether the app is on screen (and not just a small picture-in-picture window). */
    @Volatile
    var appOnScreen = false

    private val lock = Any()

    /** Whether the device lets us show notifications. */
    fun allowed(ctx: Context): Boolean = manager(ctx)?.areNotificationsEnabled() == true

    /**
     * What [profile] wants from now on. Games already on the list that [keep] says are still wanted
     * stay, as fixtures aren't loaded until a little while after the app opens.
     */
    fun sync(ctx: Context, profile: String, wanted: List<Alert>, keep: (Alert) -> Boolean) = synchronized(lock) {
        val now = System.currentTimeMillis() / 1000
        val fresh = wanted.filter { it.at > now }
        val keys = wanted.map { it.key }.toSet()
        val before = read(ctx)
        val kept = before.filter { it.profile != profile || (it.matchId.isNotEmpty() && it.key !in keys && keep(it)) }
        val all = (kept + fresh).sortedBy { it.at }.take(80)
        if (all != before) write(ctx, all)
        scheduleNext(ctx, all)
    }

    /** Signed out: nothing more to come, and nothing left showing. */
    fun clear(ctx: Context) = synchronized(lock) {
        write(ctx, emptyList())
        scheduleNext(ctx, emptyList())
        clearShown(ctx)
    }

    /** Takes away any still showing (the app's open now, and has its own pop-ups). */
    fun clearShown(ctx: Context) {
        runCatching { manager(ctx)?.cancelAll() }
    }

    /** Woken up: show whatever's due, then wait for the next. */
    fun wake(ctx: Context) = synchronized(lock) {
        val now = System.currentTimeMillis() / 1000
        val (due, later) = read(ctx).partition { it.at <= now + 5 }
        if (due.isNotEmpty()) {
            write(ctx, later)
            if (!appOnScreen) due.filter { it.until > now }.forEach { runCatching { show(ctx, it) } }
        }
        scheduleNext(ctx, later)
    }

    private fun show(ctx: Context, a: Alert) {
        val nm = manager(ctx) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Programmes and games you asked to be reminded about"
            }
        )
        val open = Intent(ctx, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            // Its own address, so two reminders never share one button.
            .setData(Uri.parse("streammania://alert/" + Uri.encode(a.profile + "/" + a.key)))
            .putExtra(EXTRA, a.toJson().toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val tv = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) || ctx.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
        @Suppress("DEPRECATION")
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(a.title)
            .setContentText(a.text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            // Fire TV only pops up the ones marked high.
            .setPriority(Notification.PRIORITY_HIGH)
            // On a TV it sits over what you're watching, so it goes by itself. A phone's just moves to
            // the notifications list, where it's useful until the programme's over.
            .setTimeoutAfter(if (tv) POPUP_MS else ((a.until * 1000) - System.currentTimeMillis()).coerceAtLeast(60_000L))
            .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_reminder), "Watch", tap).build())
        // TVs show a wide picture beside the words: the Streammania banner.
        if (tv) runCatching { n.setLargeIcon(BitmapFactory.decodeResource(ctx.resources, R.drawable.banner)) }
        nm.notify((a.profile + "/" + a.key).hashCode(), n.build())
    }

    private fun scheduleNext(ctx: Context, list: List<Alert>) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, AlertReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val next = list.minOfOrNull { it.at }
        if (next == null) {
            am.cancel(pi)
            return
        }
        val at = maxOf(next * 1000, System.currentTimeMillis() + 1_000)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun manager(ctx: Context) = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    private fun read(ctx: Context): List<Alert> = try {
        val arr = JSONArray(ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(LIST, "[]") ?: "[]")
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(Alert::of) }
    } catch (e: Exception) {
        emptyList()
    }

    private fun write(ctx: Context, list: List<Alert>) {
        val arr = JSONArray()
        for (a in list) arr.put(a.toJson())
        ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString(LIST, arr.toString()).commit()
    }
}

/** Woken for the next reminder; also after a restart or an update, when Android forgets what we asked for. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        runCatching { Alerts.wake(context.applicationContext) }
    }
}
