package com.artem.blackoutwidget

import android.content.Context
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** Fetches the schedules of all places, stores them, and repaints the widgets. Never throws except on cancellation. */
object Refresher {
    private val mutex = Mutex()

    suspend fun refresh(context: Context) {
        val ctx = context.applicationContext
        mutex.withLock {
            val now = System.currentTimeMillis()
            val places = Prefs.places(ctx)
            if (places.isNotEmpty()) {
                try {
                    refreshAll(ctx, places, now)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep the last cached schedules; just remember that this attempt failed.
                    val message = e.message ?: e.javaClass.simpleName
                    for (place in places) Prefs.saveStatus(ctx, place.id, now, message)
                }
            }
            try {
                Reminders.plan(ctx)
            } catch (e: Exception) {
                // A reminder problem must never turn a successful download into a "failed" refresh.
            }
        }
        Prefs.poke(ctx)
        ScheduleWidget().updateAll(ctx)
    }

    private suspend fun refreshAll(ctx: Context, all: List<Place>, now: Long) {
        // A place that is not filled in yet cannot be fetched; say so instead of silently skipping it.
        val ready = all.filter { it.configured }
        for (place in all) {
            if (!place.configured) {
                Prefs.saveStatus(ctx, place.id, now, ctx.getString(R.string.err_not_configured))
            }
        }
        if (ready.isEmpty()) return

        // One page load per DTEK region serves all its places: the schedule holds every queue, and the
        // house lookups of the places found by address are made from the same page.
        for ((region, inRegion) in ready.groupBy { it.region }) {
            try {
                // A queue picked by hand is still checked against the address (when there is one), to notice a renumbering.
                val lookups = inRegion.map { if (it.hasAddress) it.city to it.street else "" to "" }
                val raw = DtekClient(ctx).fetch(region, lookups)
                Prefs.saveKnownGroups(ctx, FactParser.groupIds(raw.fact))
                for ((index, place) in inRegion.withIndex()) {
                    val previous = Prefs.loadCache(ctx, place.id)
                    try {
                        val fresh = buildCache(ctx, place, raw, raw.homes.getOrNull(index), now)
                        Prefs.saveCache(ctx, place.id, fresh)
                        Prefs.saveStatus(ctx, place.id, now, null)
                        afterSuccess(ctx, place, previous, fresh)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Prefs.saveStatus(ctx, place.id, now, e.message ?: e.javaClass.simpleName)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // This region could not be loaded; keep its cached schedules and try the others.
                val message = e.message ?: e.javaClass.simpleName
                for (place in inRegion) Prefs.saveStatus(ctx, place.id, now, message)
            }
        }
    }

    private fun buildCache(ctx: Context, place: Place, raw: DtekClient.Raw, home: String?, now: Long): Cache {
        // Exactly one source is in use, chosen in settings: the queue picked by hand, or the address.
        var group = if (place.byGroup) GroupUtil.normalizeGroup(place.manualGroup) else null
        // The queue DTEK names for the address today (also for a hand-picked queue, to spot a renumbering).
        val live = if (place.hasAddress && home != null) FactParser.groupForHouse(home, place.house) else null
        if (group == null && place.usesAddress && live != null) {
            group = live
            val before = place.detectedGroup
            Prefs.saveDetectedGroup(ctx, place.id, live)
            if (before.isNotBlank() && before != live) Notifier.groupChanged(ctx, place, before, live, offer = false)
        }
        // Never fall back to an old detected group when the user picked a queue by hand.
        if (group == null && !place.byGroup) group = place.detectedGroup.ifBlank { null }
        // No queue of its own: the neighbours' queue, if the person chose it. It is read from today's
        // house list when possible, so it follows DTEK, and the saved one is the fallback.
        var approx = false
        if (group == null && place.usesAddress && place.neighborGroup.isNotBlank()) {
            val live = home?.let { AddressValidator.streetGroup(AddressParsing.parseHouses(it)) }
            group = live ?: GroupUtil.normalizeGroup(place.neighborGroup)
            approx = group != null
        }
        if (group == null) {
            // During an emergency outage DTEK names no group for most houses. The outage itself is still
            // worth showing: an all-day-on baseline with the emergency laid over it, until a group is known.
            val emergency = if (place.usesAddress && home != null) FactParser.emergencyForHouse(home, place.house, now) else null
            if (emergency != null) {
                val today = java.time.LocalDate.now(ScheduleLogic.ZONE)
                val baseline = (0..1L).associate { today.plusDays(it) to (1..24).associateWith { "yes" } }
                return Cache(now, FactParser.updateStamp(raw.fact), "", ScheduleLogic.overlayEmergency(baseline, emergency), emergency)
            }
            val extra = raw.warning?.let { " ($it)" } ?: ""
            throw DtekException(ctx.getString(R.string.err_no_group) + extra)
        }

        val planned = FactParser.parseGroupDays(raw.fact, group)
        if (planned.isEmpty()) {
            // The queue is not in DTEK's schedule any more (the queues were renumbered): offer the address's new one.
            val available = FactParser.groupIds(raw.fact)
            if (available.isNotEmpty() && group !in available) {
                val replacement = live?.takeIf { it != group && it in available }
                Notifier.groupChanged(ctx, place, group, replacement, offer = true)
            }
            throw DtekException(ctx.getString(R.string.err_no_days, group))
        }
        // An emergency outage at the address (only known for places found by address) overrides the schedule.
        val emergency = if (place.usesAddress && home != null) FactParser.emergencyForHouse(home, place.house, now) else null
        val days = if (emergency != null) ScheduleLogic.overlayEmergency(planned, emergency) else planned
        return Cache(now, FactParser.updateStamp(raw.fact), group, days, emergency, approx)
    }

    /** Notifies about changes against the previous download of this place. */
    private fun afterSuccess(ctx: Context, place: Place, previous: Cache?, fresh: Cache) {
        try {
            if (!place.notify) return
            val s = Prefs.load(ctx)
            val today = LocalDate.now(ScheduleLogic.ZONE)
            val events = ChangeDetector.diff(previous, fresh, today).filter {
                when (it) {
                    is ScheduleEvent.Published -> s.notifyTomorrow
                    is ScheduleEvent.Changed -> s.notifyChanged
                }
            }
            if (events.isNotEmpty()) Notifier.scheduleEvents(ctx, place, events, fresh, today)
        } catch (e: Exception) {
            // A notification problem must never turn a successful download into a "failed" refresh.
        }
    }
}
