package com.artem.blackoutwidget

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.LocalDate
import kotlin.random.Random
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Builds and shows the app's notifications. Texts come from string resources (Ukrainian / English). */
object Notifier {
    private const val CH_CHANGES = "schedule_changes"
    private const val CH_REMINDERS = "reminders"
    private const val GROUP_ID = 7_000

    /** False when the user has not granted (Android 13+) or has turned off notifications for the app. */
    fun canPost(ctx: Context): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CH_CHANGES,
                ctx.getString(R.string.channel_changes),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CH_REMINDERS,
                ctx.getString(R.string.channel_reminders),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
    }

    /** "Tomorrow's schedule published" / "Today's schedule changed", with the new power-off hours. */
    fun scheduleEvents(ctx: Context, place: Place, events: List<ScheduleEvent>, cache: Cache, today: LocalDate) {
        for (e in events) {
            val hours = cache.days[e.date] ?: continue
            val day = dayWord(ctx, e.date, today)
            val title = when (e) {
                is ScheduleEvent.Published -> ctx.getString(R.string.notif_published_title, day)
                is ScheduleEvent.Changed -> ctx.getString(R.string.notif_changed_title, day)
            }
            val ranges = ScheduleSummary.offRanges(e.date, hours)
            val text = if (ranges.isEmpty()) {
                ctx.getString(R.string.notif_no_outages)
            } else {
                ctx.getString(R.string.notif_off_ranges, ranges.joinToString(", "))
            }
            val kind = if (e is ScheduleEvent.Published) 1 else 2
            post(ctx, CH_CHANGES, kind * 1000 + e.date.dayOfYear, title, text, place)
        }
    }

    private fun placeName(ctx: Context, place: Place) = place.name.ifBlank { ctx.getString(R.string.default_home_name) }

    /**
     * DTEK's queue for a place changed. [offer] = the old queue is gone: with a [to] queue the notification offers
     * to switch (one tap), without one it asks to pick a queue; otherwise the switch already happened.
     */
    fun groupChanged(ctx: Context, place: Place, from: String, to: String?, offer: Boolean) {
        val old = from.removePrefix("GPV")
        val new = to?.removePrefix("GPV")
        if (!Prefs.firstTimeGroupNote(ctx, place.id, "$from>$to")) return
        val name = placeName(ctx, place)
        val text = when {
            !offer -> ctx.getString(R.string.notif_group_done, name, old, new)
            new != null -> ctx.getString(R.string.notif_group_offer, name, old, new)
            else -> ctx.getString(R.string.notif_group_gone, name, old)
        }
        post(ctx, CH_CHANGES, GROUP_ID, ctx.getString(R.string.notif_group_title), text, place) { builder ->
            if (offer && to != null) {
                val apply = Intent(ctx, GroupChangeReceiver::class.java)
                    .putExtra(GroupChangeReceiver.EXTRA_PLACE, place.id)
                    .putExtra(GroupChangeReceiver.EXTRA_GROUP, to)
                    .setData(Uri.parse("blackout://group/${place.id}/$to"))
                builder.addAction(
                    0,
                    ctx.getString(R.string.notif_group_action, new),
                    PendingIntent.getBroadcast(ctx, 100 + slotOf(ctx, place), apply, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
            }
        }
    }

    fun cancelGroupChange(ctx: Context, placeId: String) {
        val place = Prefs.place(ctx, placeId) ?: return
        NotificationManagerCompat.from(ctx).cancel(GROUP_ID + slotOf(ctx, place) * 1_000_000)
    }

    private fun slotOf(ctx: Context, place: Place): Int =
        Prefs.places(ctx).indexOfFirst { it.id == place.id }.coerceAtLeast(0) % 20

    /**
     * One reminder. The title says it at once: "Power off in an hour", "Power back in 30 minutes", or at the
     * moment itself "Power off now" - always in this one fixed wording. With playful notifications on, the same
     * facts come in a cheerful wording drawn from a pool of variants.
     */
    fun reminder(ctx: Context, place: Place, r: Reminder, canSkip: Boolean = false) {
        val at = ScheduleLogic.hm(r.change.at)
        val next = r.followedBy?.let { ScheduleLogic.hm(it.at) }
        val changeMs = r.change.at.atZone(ScheduleLogic.ZONE).toInstant().toEpochMilli()
        val soft = Prefs.load(ctx).softNotifications
        val lead = if (r.leadMinutes > 0) leadIn(ctx, r.leadMinutes) else ""
        val toOn = r.change.toOn
        val title: String
        val text: String
        if (soft) {
            fun pick(array: Int) = pickVariant(ctx, array)
            if (r.leadMinutes > 0) {
                title = pick(if (toOn) R.array.soft_on_lead_t else R.array.soft_off_lead_t).format(lead)
                val body = pick(if (toOn) R.array.soft_on_lead_b else R.array.soft_off_lead_b).format(at)
                text = if (next != null) body + " " + ctx.getString(if (toOn) R.string.soft_on_then else R.string.soft_off_then, next) else body
            } else {
                title = pick(if (toOn) R.array.soft_on_now_t else R.array.soft_off_now_t)
                text = if (next != null) pick(if (toOn) R.array.soft_on_now_b else R.array.soft_off_now_b).format(next)
                else ctx.getString(R.string.soft_unknown)
            }
        } else if (r.leadMinutes > 0) {
            title = ctx.getString(if (toOn) R.string.reminder_on_title else R.string.reminder_off_title, lead)
            text = if (next != null) {
                ctx.getString(if (toOn) R.string.reminder_on_text_until else R.string.reminder_off_text_until, at, next)
            } else {
                ctx.getString(if (toOn) R.string.reminder_on_text else R.string.reminder_off_text, at)
            }
        } else {
            title = ctx.getString(if (toOn) R.string.reminder_on_now_title else R.string.reminder_off_now_title)
            text = if (next != null) {
                ctx.getString(if (toOn) R.string.reminder_on_now_text_until else R.string.reminder_off_now_text_until, next)
            } else {
                ctx.getString(R.string.reminder_now_text_unknown)
            }
        }
        // Reminders for the same change share an id, so a later one replaces an earlier one.
        post(ctx, CH_REMINDERS, reminderId(r.change.at), title, text, place) { builder ->
            if (canSkip) {
                val skip = Intent(ctx, SkipReminderReceiver::class.java)
                    .putExtra(SkipReminderReceiver.EXTRA_PLACE, place.id)
                    .putExtra(SkipReminderReceiver.EXTRA_CHANGE, changeMs)
                    .setData(Uri.parse("blackout://skip/${place.id}/$changeMs"))
                builder.addAction(
                    0,
                    ctx.getString(R.string.reminder_skip),
                    PendingIntent.getBroadcast(ctx, 200 + slotOf(ctx, place), skip, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
            }
        }
    }

    /**
     * A random item of a pool of playful texts, never the one used last time for that pool (so two reminders in a
     * row never read the same). Titles and bodies are drawn separately, which multiplies the variety.
     */
    private fun pickVariant(ctx: Context, array: Int): String {
        val pool = ctx.resources.getStringArray(array)
        val memory = ctx.applicationContext.getSharedPreferences("softpick", Context.MODE_PRIVATE)
        val key = ctx.resources.getResourceEntryName(array)
        val last = memory.getInt(key, -1)
        var index = Random.nextInt(pool.size)
        if (pool.size > 1 && index == last) index = (index + 1 + Random.nextInt(pool.size - 1)) % pool.size
        memory.edit().putInt(key, index).apply()
        return pool[index]
    }

    /** "in an hour", "in 30 minutes" - what follows "Power off" in the title. */
    private fun leadIn(ctx: Context, minutes: Int): String = when (minutes) {
        60 -> ctx.getString(R.string.lead_in_60)
        30 -> ctx.getString(R.string.lead_in_30)
        15 -> ctx.getString(R.string.lead_in_15)
        else -> ctx.getString(R.string.lead_in_other, leadText(ctx, minutes))
    }

    private fun reminderId(change: LocalDateTime): Int =
        10_000 + (change.toLocalDate().toEpochDay() % 1000).toInt() * 100 + change.hour * 2 + change.minute / 30

    fun cancelReminder(ctx: Context, placeId: String, changeAtMillis: Long) {
        val place = Prefs.place(ctx, placeId) ?: return
        val change = java.time.Instant.ofEpochMilli(changeAtMillis).atZone(ScheduleLogic.ZONE).toLocalDateTime()
        NotificationManagerCompat.from(ctx).cancel(reminderId(change) + slotOf(ctx, place) * 1_000_000)
    }

    /** Shows a test notification. Returns false when notifications are blocked. */
    fun test(ctx: Context): Boolean =
        post(ctx, CH_CHANGES, 9_999, ctx.getString(R.string.notif_test_title), ctx.getString(R.string.notif_test_text))

    private fun leadText(ctx: Context, minutes: Int): String =
        if (minutes % 60 == 0) {
            ctx.getString(R.string.hours_short, minutes / 60)
        } else {
            ctx.getString(R.string.minutes_short, minutes)
        }

    private fun dayWord(ctx: Context, date: LocalDate, today: LocalDate): String = when (date) {
        today -> ctx.getString(R.string.day_today)
        today.plusDays(1) -> ctx.getString(R.string.day_tomorrow)
        else -> date.format(DateTimeFormatter.ofPattern("dd.MM"))
    }

    /**
     * Shows one notification. With several places the place name is shown on it and tapping it opens that
     * place; each place also gets its own range of ids, so notifications of different places never replace
     * each other.
     */
    @SuppressLint("MissingPermission")
    private fun post(
        ctx: Context, channel: String, id: Int, title: String, text: String, place: Place? = null,
        customize: (NotificationCompat.Builder) -> Unit = {},
    ): Boolean {
        if (!canPost(ctx)) return false
        ensureChannels(ctx)
        val places = Prefs.places(ctx)
        val slot = if (place == null) 0 else places.indexOfFirst { it.id == place.id }.coerceAtLeast(0) % 20
        val open = PendingIntent.getActivity(
            ctx,
            slot,
            MainActivity.openIntent(ctx, place?.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(
                if (channel == CH_REMINDERS) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_STATUS,
            )
        if (place != null && places.size > 1) {
            builder.setSubText(place.name.ifBlank { ctx.getString(R.string.default_home_name) })
        }
        customize(builder)
        NotificationManagerCompat.from(ctx).notify(id + slot * 1_000_000, builder.build())
        return true
    }
}
