package com.artem.blackoutwidget

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDateTime
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Options that are the same for every place: widget look and notifications. */
data class Settings(
    val darkAlpha: Float = 0.85f,
    val lightAlpha: Float = 0.85f,
    /** Multiplies the size of the period times on the widget (1.0 = automatic fit). */
    val textScale: Float = 1f,
    /** Notify when a known day's on/off hours change. */
    val notifyChanged: Boolean = true,
    /** Notify when a new day (tomorrow) appears in the schedule. */
    val notifyTomorrow: Boolean = true,
    /** Reminders about power going off: 60, 30 and 15 minutes before, and at the moment. */
    val offLead60: Boolean = false,
    val offLead30: Boolean = false,
    val offLead15: Boolean = false,
    val offAtChange: Boolean = false,
    /** The same for power coming back. */
    val onLead60: Boolean = false,
    val onLead30: Boolean = false,
    val onLead15: Boolean = false,
    val onAtChange: Boolean = false,
    /** Draw the schedule together with an emergency outage: the upper half of a cell red, the lower half the schedule. */
    val parallelEmergency: Boolean = false,
    /** 0 = the widget shows the current day; 6, 8, 12, 16 or 24 = the next that many hours, starting now. */
    val windowHours: Int = 0,
    /** Cheerful reminder texts, with a smile even for bad news. */
    val softNotifications: Boolean = false,
) {
    fun reminderOptions(): NotifyOptions {
        fun leads(l60: Boolean, l30: Boolean, l15: Boolean) =
            listOfNotNull(60.takeIf { l60 }, 30.takeIf { l30 }, 15.takeIf { l15 }).toSet()
        return NotifyOptions(
            KindOptions(leads(offLead60, offLead30, offLead15), offAtChange),
            KindOptions(leads(onLead60, onLead30, onLead15), onAtChange),
        )
    }

    /** True if any notification at all is switched on. */
    val anyNotification: Boolean
        get() = notifyChanged || notifyTomorrow || reminderOptions().enabled
}

data class Status(val lastAttemptMillis: Long, val lastError: String?)

object Prefs {
    /** The place that existed before the app could have several. Its data keeps the old storage keys. */
    private const val MAIN = "main"
    private const val PENDING_TTL_MS = 3 * 60 * 1000L

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // ---- Global settings ----

    /**
     * Emits whenever anything in the settings file changes. The widget listens to it from inside its
     * composition: Glance keeps a composition alive for a while and does not rebuild it on update(),
     * so the widget has to notice new data (a day switch, a chosen place, a download) by itself.
     */
    fun changes(ctx: Context): Flow<Unit> = callbackFlow {
        val prefs = sp(ctx)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    /** Makes every open widget rebuild itself (time passed, so "now" moved). */
    fun poke(ctx: Context) {
        sp(ctx).edit().putLong("poke", System.currentTimeMillis()).apply()
    }

    fun load(ctx: Context): Settings {
        val p = sp(ctx)
        val d = Settings()
        return Settings(
            darkAlpha = p.getFloat("darkAlpha", d.darkAlpha),
            lightAlpha = p.getFloat("lightAlpha", d.lightAlpha),
            textScale = p.getFloat("textScale", d.textScale),
            notifyChanged = p.getBoolean("notifyChanged", d.notifyChanged),
            notifyTomorrow = p.getBoolean("notifyTomorrow", d.notifyTomorrow),
            // Before off/on were set apart, one set of options served both (and two switches chose which kind).
            offLead60 = p.flag("offLead60", "lead60", "remindOff"),
            offLead30 = p.flag("offLead30", "lead30", "remindOff"),
            offLead15 = p.flag("offLead15", "lead15", "remindOff"),
            offAtChange = p.flag("offAtChange", "atChange", "remindOff"),
            onLead60 = p.flag("onLead60", "lead60", "remindOn"),
            onLead30 = p.flag("onLead30", "lead30", "remindOn"),
            onLead15 = p.flag("onLead15", "lead15", "remindOn"),
            onAtChange = p.flag("onAtChange", "atChange", "remindOn"),
            parallelEmergency = p.getBoolean("parallelEmergency", d.parallelEmergency),
            windowHours = p.getInt("windowHours", d.windowHours),
            softNotifications = p.getBoolean("softNotifications", d.softNotifications),
        )
    }

    fun saveWindowHours(ctx: Context, hours: Int) {
        sp(ctx).edit().putInt("windowHours", hours).apply()
    }

    fun parallelEmergency(ctx: Context): Boolean = sp(ctx).getBoolean("parallelEmergency", false)

    fun saveParallelEmergency(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean("parallelEmergency", on).apply()
    }

    /** A new-style option; when it was never saved, the old shared option, if its kind switch was on (default). */
    private fun android.content.SharedPreferences.flag(key: String, legacy: String, legacyKind: String): Boolean =
        if (contains(key)) getBoolean(key, false) else getBoolean(legacy, false) && getBoolean(legacyKind, true)

    /** The changes of a place for which the person pressed "stop reminding" (epoch millis), without the past ones. */
    fun skippedChanges(ctx: Context, placeId: String): Set<LocalDateTime> {
        val nowMs = System.currentTimeMillis()
        return (sp(ctx).getStringSet("skip_$placeId", emptySet()) ?: emptySet())
            .mapNotNull { it.toLongOrNull() }
            .filter { it > nowMs - 60 * 60 * 1000L }
            .map { java.time.Instant.ofEpochMilli(it).atZone(ScheduleLogic.ZONE).toLocalDateTime() }
            .toSet()
    }

    fun skipChange(ctx: Context, placeId: String, changeAtMillis: Long) {
        val keep = (sp(ctx).getStringSet("skip_$placeId", emptySet()) ?: emptySet())
            .filter { (it.toLongOrNull() ?: 0L) > System.currentTimeMillis() - 60 * 60 * 1000L }
        sp(ctx).edit().putStringSet("skip_$placeId", (keep + changeAtMillis.toString()).toSet()).apply()
    }

    fun saveNotify(ctx: Context, s: Settings) {
        sp(ctx).edit()
            .putBoolean("softNotifications", s.softNotifications)
            .putBoolean("notifyChanged", s.notifyChanged)
            .putBoolean("notifyTomorrow", s.notifyTomorrow)
            .putBoolean("offLead60", s.offLead60)
            .putBoolean("offLead30", s.offLead30)
            .putBoolean("offLead15", s.offLead15)
            .putBoolean("offAtChange", s.offAtChange)
            .putBoolean("onLead60", s.onLead60)
            .putBoolean("onLead30", s.onLead30)
            .putBoolean("onLead15", s.onLead15)
            .putBoolean("onAtChange", s.onAtChange)
            .apply()
    }

    fun saveAppearance(ctx: Context, dark: Float, light: Float, textScale: Float) {
        sp(ctx).edit()
            .putFloat("darkAlpha", dark)
            .putFloat("lightAlpha", light)
            .putFloat("textScale", textScale)
            .apply()
    }

    // ---- Places ----

    @Synchronized
    fun places(ctx: Context): List<Place> {
        val p = sp(ctx)
        val json = p.getString("places", null)
        if (json != null) {
            return try {
                PlaceJson.fromJson(json)
            } catch (e: Exception) {
                emptyList()
            }
        }
        // First start of a version with several places: carry the single old place over.
        val migrated = legacyPlace(ctx)
        val list = if (migrated != null) listOf(migrated) else emptyList()
        p.edit().putString("places", PlaceJson.toJson(list)).apply()
        return list
    }

    fun place(ctx: Context, id: String?): Place? = if (id == null) null else places(ctx).firstOrNull { it.id == id }

    @Synchronized
    fun savePlace(ctx: Context, place: Place) {
        val list = places(ctx).toMutableList()
        val index = list.indexOfFirst { it.id == place.id }
        if (index >= 0) list[index] = place else list.add(place)
        sp(ctx).edit().putString("places", PlaceJson.toJson(list)).apply()
    }

    /** Stores the places in the order of [ids]; places missing from [ids] keep their relative order at the end. */
    @Synchronized
    fun reorderPlaces(ctx: Context, ids: List<String>) {
        val current = places(ctx)
        val byId = current.associateBy { it.id }
        val ordered = ids.mapNotNull { byId[it] } + current.filter { it.id !in ids }
        sp(ctx).edit().putString("places", PlaceJson.toJson(ordered)).apply()
    }

    /** Removes the place together with its stored schedule and every widget that showed it. */
    @Synchronized
    fun deletePlace(ctx: Context, id: String) {
        val list = places(ctx).filter { it.id != id }
        val p = sp(ctx)
        val edit = p.edit().putString("places", PlaceJson.toJson(list))
        edit.remove(cacheKey(id)).remove(attemptKey(id)).remove(errorKey(id))
        for (key in p.all.keys) {
            if (key.startsWith("widget_") && p.getString(key, null) == id) edit.remove(key)
        }
        edit.apply()
    }

    @Synchronized
    fun saveDetectedGroup(ctx: Context, id: String, group: String) {
        val current = place(ctx, id) ?: return
        if (current.detectedGroup != group) savePlace(ctx, current.copy(detectedGroup = group))
    }

    /** Switches the queue in use for a place: the hand-picked one, or the one found from the address. */
    @Synchronized
    fun applyGroup(ctx: Context, id: String, group: String) {
        val current = place(ctx, id) ?: return
        savePlace(ctx, if (current.byGroup) current.copy(manualGroup = group) else current.copy(detectedGroup = group))
        sp(ctx).edit().remove("groupNote_$id").apply()
    }

    /** The queues DTEK's schedule had at the last download, for the queue picker. */
    fun knownGroups(ctx: Context): List<String> =
        (sp(ctx).getString("knownGroups", "") ?: "").split(',').filter { GroupUtil.normalizeGroup(it) != null }

    fun saveKnownGroups(ctx: Context, groups: List<String>) {
        if (groups.isNotEmpty()) sp(ctx).edit().putString("knownGroups", groups.joinToString(",")).apply()
    }

    /** True the first time a given queue change of a place is reported, so it is not notified on every refresh. */
    fun firstTimeGroupNote(ctx: Context, id: String, note: String): Boolean {
        val p = sp(ctx)
        if (p.getString("groupNote_$id", null) == note) return false
        p.edit().putString("groupNote_$id", note).apply()
        return true
    }

    private fun legacyPlace(ctx: Context): Place? {
        val p = sp(ctx)
        val d = Place(id = MAIN)
        val street = p.getString("street", d.street) ?: d.street
        val manual = p.getString("manualGroup", "") ?: ""
        val detected = p.getString("detectedGroup", "") ?: ""
        if (street.isBlank() && manual.isBlank() && detected.isBlank()) return null
        return Place(
            id = MAIN,
            name = p.getString("name", d.name) ?: d.name,
            city = p.getString("city", d.city) ?: d.city,
            street = street,
            house = p.getString("house", d.house) ?: d.house,
            // Older versions had no switch: a hand-picked group simply overrode the address.
            byGroup = if (p.contains("byGroup")) p.getBoolean("byGroup", false) else manual.isNotBlank(),
            manualGroup = manual,
            detectedGroup = detected,
        )
    }

    // ---- Widgets: which place each one shows ----

    fun widgetPlaceId(ctx: Context, appWidgetId: Int): String? = sp(ctx).getString("widget_$appWidgetId", null)

    fun assignWidget(ctx: Context, appWidgetId: Int, placeId: String) {
        sp(ctx).edit().putString("widget_$appWidgetId", placeId).apply()
    }

    fun forgetWidget(ctx: Context, appWidgetId: Int) {
        sp(ctx).edit().remove("widget_$appWidgetId").remove("tomorrow_$appWidgetId").apply()
    }

    /** Whether this widget currently shows tomorrow instead of today (the choice lasts until midnight). */
    fun isTomorrowShown(ctx: Context, appWidgetId: Int, today: java.time.LocalDate): Boolean =
        sp(ctx).getString("tomorrow_$appWidgetId", null) == today.toString()

    fun toggleTomorrow(ctx: Context, appWidgetId: Int, today: java.time.LocalDate) {
        val edit = sp(ctx).edit()
        if (isTomorrowShown(ctx, appWidgetId, today)) {
            edit.remove("tomorrow_$appWidgetId")
        } else {
            edit.putString("tomorrow_$appWidgetId", today.toString())
        }
        edit.apply()
    }

    /** "Add widget" pressed in a place's editor: the next widget that is added shows that place. */
    fun setPendingWidgetPlace(ctx: Context, placeId: String?) {
        val edit = sp(ctx).edit()
        if (placeId == null) {
            edit.remove("pendingWidgetPlace").remove("pendingWidgetAt")
        } else {
            edit.putString("pendingWidgetPlace", placeId).putLong("pendingWidgetAt", System.currentTimeMillis())
        }
        edit.apply()
    }

    fun takePendingWidgetPlace(ctx: Context): String? {
        val p = sp(ctx)
        val id = p.getString("pendingWidgetPlace", null)
        val at = p.getLong("pendingWidgetAt", 0L)
        setPendingWidgetPlace(ctx, null)
        return if (id != null && System.currentTimeMillis() - at < PENDING_TTL_MS) id else null
    }

    // ---- Per-place schedule and refresh status ----

    private fun cacheKey(id: String) = if (id == MAIN) "cache" else "cache_$id"
    private fun attemptKey(id: String) = if (id == MAIN) "lastAttempt" else "lastAttempt_$id"
    private fun errorKey(id: String) = if (id == MAIN) "lastError" else "lastError_$id"

    fun loadCache(ctx: Context, placeId: String): Cache? {
        val json = sp(ctx).getString(cacheKey(placeId), null) ?: return null
        return try {
            CacheJson.fromJson(json)
        } catch (e: Exception) {
            null
        }
    }

    fun saveCache(ctx: Context, placeId: String, cache: Cache) {
        sp(ctx).edit().putString(cacheKey(placeId), CacheJson.toJson(cache)).apply()
    }

    fun loadStatus(ctx: Context, placeId: String): Status {
        val p = sp(ctx)
        return Status(p.getLong(attemptKey(placeId), 0L), p.getString(errorKey(placeId), null))
    }

    fun saveStatus(ctx: Context, placeId: String, attemptMillis: Long, error: String?) {
        sp(ctx).edit().putLong(attemptKey(placeId), attemptMillis).putString(errorKey(placeId), error).apply()
    }

    // ---- Reminders ----

    /** Reminders whose time is at or before this moment (epoch millis) were already shown or skipped. */
    fun loadHandledUntil(ctx: Context): Long = sp(ctx).getLong("handledUntil", 0L)

    fun saveHandledUntil(ctx: Context, millis: Long) {
        sp(ctx).edit().putLong("handledUntil", millis).apply()
    }
}
