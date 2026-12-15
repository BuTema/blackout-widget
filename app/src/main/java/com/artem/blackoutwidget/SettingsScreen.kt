package com.artem.blackoutwidget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.clickable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.launch

internal val ALL_GROUPS = (1..6).flatMap { major -> (1..2).map { minor -> "GPV$major.$minor" } }

/** App settings: notifications and the look of the widget. (Places live on the home screen.) */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = remember { Prefs.load(ctx) }

    var darkAlpha by remember { mutableStateOf(initial.darkAlpha) }
    var lightAlpha by remember { mutableStateOf(initial.lightAlpha) }
    var textScale by remember { mutableStateOf(initial.textScale) }

    var notifyChanged by remember { mutableStateOf(initial.notifyChanged) }
    var notifyTomorrow by remember { mutableStateOf(initial.notifyTomorrow) }
    var offLead60 by remember { mutableStateOf(initial.offLead60) }
    var offLead30 by remember { mutableStateOf(initial.offLead30) }
    var offLead15 by remember { mutableStateOf(initial.offLead15) }
    var offAtChange by remember { mutableStateOf(initial.offAtChange) }
    var onLead60 by remember { mutableStateOf(initial.onLead60) }
    var onLead30 by remember { mutableStateOf(initial.onLead30) }
    var onLead15 by remember { mutableStateOf(initial.onLead15) }
    var onAtChange by remember { mutableStateOf(initial.onAtChange) }
    var parallelEmergency by remember { mutableStateOf(initial.parallelEmergency) }
    var windowHours by remember { mutableStateOf(initial.windowHours) }
    var softNotifications by remember { mutableStateOf(initial.softNotifications) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    // Bumped when the permission dialog closes, so the "blocked" notice is re-evaluated.
    var permissionTick by remember { mutableIntStateOf(0) }

    fun current() = Settings(
        darkAlpha = darkAlpha,
        lightAlpha = lightAlpha,
        textScale = textScale,
        notifyChanged = notifyChanged,
        notifyTomorrow = notifyTomorrow,
        offLead60 = offLead60,
        offLead30 = offLead30,
        offLead15 = offLead15,
        offAtChange = offAtChange,
        onLead60 = onLead60,
        onLead30 = onLead30,
        onLead15 = onLead15,
        onAtChange = onAtChange,
        parallelEmergency = parallelEmergency,
        windowHours = windowHours,
        softNotifications = softNotifications,
    )

    fun repaint() {
        scope.launch { ScheduleWidget().updateAll(ctx) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionTick++
    }

    fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Notifier.canPost(ctx)) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Stores the notification options at once (no save button) and re-arms the reminder alarm. */
    fun notifyOptionChanged(switchedOn: Boolean) {
        Prefs.saveNotify(ctx, current())
        Reminders.onSettingsChanged(ctx)
        // Notifications also need the background refresh to be running, widget or not.
        Scheduler.ensure(ctx)
        testMessage = null
        if (switchedOn) askNotificationPermission()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Title in the middle of the row, a plain arrow on the left.
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
            }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineMedium)
        }

        // ---- Language: the person's choice, the system never changes it ----
        SectionCard(stringResource(R.string.language_title)) {
            ChoiceRow(
                dialogTitle = stringResource(R.string.language_title),
                options = L10n.SUPPORTED.map { Choice(it, stringResource(L10n.nameOf(it))) },
                selected = L10n.active,
                onSelect = { language ->
                    if (L10n.active != language) {
                        L10n.set(ctx, language)
                        val app = ctx.applicationContext
                        Notifier.ensureChannels(app)
                        scope.launch { ScheduleWidget().updateAll(app) }
                        ctx.findActivity()?.recreate()
                    }
                },
            )
        }

        // ---- What the widget's graph covers ----
        SectionCard(stringResource(R.string.window_card)) {
            ChoiceRow(
                dialogTitle = stringResource(R.string.window_card),
                options = listOf(0, 6, 8, 12, 16, 24).map { hours ->
                    if (hours == 0) {
                        Choice(hours, stringResource(R.string.window_day), stringResource(R.string.window_day_desc))
                    } else {
                        Choice(hours, stringResource(R.string.window_hours, hours))
                    }
                },
                selected = windowHours,
                onSelect = { hours ->
                    windowHours = hours
                    Prefs.saveWindowHours(ctx, hours)
                    repaint()
                },
            )
            Text(
                stringResource(R.string.window_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ---- Emergency outages next to the schedule ----
        SectionCard(stringResource(R.string.parallel_card)) {
            SwitchRow(stringResource(R.string.parallel_title), parallelEmergency) {
                parallelEmergency = it
                Prefs.saveParallelEmergency(ctx, it)
                repaint()
            }
            Text(
                stringResource(R.string.parallel_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ---- Notifications ----
        SectionCard(stringResource(R.string.notifications)) {
            SwitchRow(stringResource(R.string.notify_changed), notifyChanged) {
                notifyChanged = it
                notifyOptionChanged(it)
            }
            SwitchRow(stringResource(R.string.notify_tomorrow), notifyTomorrow) {
                notifyTomorrow = it
                notifyOptionChanged(it)
            }

            Text(
                stringResource(R.string.reminders_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp),
            )
            RemindersRow(
                label = stringResource(R.string.remind_off),
                lead60 = offLead60, lead30 = offLead30, lead15 = offLead15, atChange = offAtChange,
                onLead60 = { offLead60 = it; notifyOptionChanged(it) },
                onLead30 = { offLead30 = it; notifyOptionChanged(it) },
                onLead15 = { offLead15 = it; notifyOptionChanged(it) },
                onAtChange = { offAtChange = it; notifyOptionChanged(it) },
            )
            RemindersRow(
                label = stringResource(R.string.remind_on),
                lead60 = onLead60, lead30 = onLead30, lead15 = onLead15, atChange = onAtChange,
                onLead60 = { onLead60 = it; notifyOptionChanged(it) },
                onLead30 = { onLead30 = it; notifyOptionChanged(it) },
                onLead15 = { onLead15 = it; notifyOptionChanged(it) },
                onAtChange = { onAtChange = it; notifyOptionChanged(it) },
            )

            SwitchRow(stringResource(R.string.soft_title), softNotifications) {
                softNotifications = it
                notifyOptionChanged(false)
            }
            Text(
                stringResource(R.string.soft_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // permissionTick is read so this is re-evaluated after the permission dialog closes.
            val blocked = permissionTick >= 0 && current().anyNotification && !Notifier.canPost(ctx)
            if (blocked) {
                Text(
                    stringResource(R.string.notif_blocked),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        // If the system will not ask again, this is the way to turn them back on.
                        ctx.startActivity(
                            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName),
                        )
                    },
                ) {
                    Text(stringResource(R.string.notif_allow))
                }
            }

            // Reminders at the exact minute need the "alarms & reminders" permission; without it they are a few minutes late.
            val alarms = ctx.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
            val inexact = permissionTick >= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                current().reminderOptions().enabled && !alarms.canScheduleExactAlarms()
            if (inexact) {
                Text(stringResource(R.string.exact_alarm_hint), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        ctx.startActivity(
                            Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                .setData(android.net.Uri.parse("package:" + ctx.packageName)),
                        )
                    },
                ) {
                    Text(stringResource(R.string.exact_alarm_allow))
                }
            }

            val testSent = stringResource(R.string.notif_test_sent)
            val testBlocked = stringResource(R.string.notif_blocked)
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = { testMessage = if (Notifier.test(ctx)) testSent else testBlocked },
            ) {
                Text(stringResource(R.string.notif_test))
            }
            testMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }

        // ---- Widget ----
        SectionCard(stringResource(R.string.settings_widget_card)) {
            Text(stringResource(R.string.text_size, (textScale * 100).toInt()))
            Slider(
                value = textScale,
                onValueChange = { textScale = it },
                onValueChangeFinished = {
                    Prefs.saveAppearance(ctx, darkAlpha, lightAlpha, textScale)
                    repaint()
                },
                valueRange = 0.6f..1.6f,
            )
            Text(stringResource(R.string.transparency), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.transparency_dark, (darkAlpha * 100).toInt()))
            Slider(
                value = darkAlpha,
                onValueChange = { darkAlpha = it },
                onValueChangeFinished = {
                    Prefs.saveAppearance(ctx, darkAlpha, lightAlpha, textScale)
                    repaint()
                },
                valueRange = 0f..1f,
            )
            Text(stringResource(R.string.transparency_light, (lightAlpha * 100).toInt()))
            Slider(
                value = lightAlpha,
                onValueChange = { lightAlpha = it },
                onValueChangeFinished = {
                    Prefs.saveAppearance(ctx, darkAlpha, lightAlpha, textScale)
                    repaint()
                },
                valueRange = 0f..1f,
            )
        }

        // ---- About: version and the update check ----
        SectionCard(stringResource(R.string.settings_about_card)) {
            var showChanges by remember { mutableStateOf(false) }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.version_label, BuildConfig.VERSION_NAME + " (" + BuildConfig.COMMIT + ")"),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showChanges = true }) { Text(stringResource(R.string.whats_new_title)) }
            }
            if (showChanges) {
                val changes = remember { Changelog.recent(ctx) }
                WhatsNewDialog(changes) { showChanges = false }
            }
            if (AppUpdater.enabled) {
                var checking by remember { mutableStateOf(false) }
                var found by remember { mutableStateOf<UpdateInfo?>(null) }
                var status by remember { mutableStateOf<String?>(null) }
                val latest = stringResource(R.string.update_latest)
                val failed = stringResource(R.string.update_failed)
                val available = stringResource(R.string.update_found)
                val download by UpdateState.download.collectAsState()
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !checking && !download.active,
                    onClick = {
                        checking = true
                        status = null
                        scope.launch {
                            val result = AppUpdater.checkNow(ctx)
                            found = result.info
                            status = when {
                                result.failed -> failed
                                result.info != null -> available
                                else -> latest
                            }
                            checking = false
                        }
                    },
                ) {
                    if (checking) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(if (checking) R.string.update_checking else R.string.update_check))
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                found?.let { update ->
                    if (update.notes.isNotBlank()) {
                        Text(stringResource(R.string.whats_new_title), style = MaterialTheme.typography.titleSmall)
                        Text(update.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !download.active && !checking,
                        onClick = { AppUpdater.install(ctx, update) },
                    ) {
                        Text(stringResource(R.string.update_install))
                    }
                    DownloadProgress(download)
                }
            }
        }
        Spacer(Modifier.padding(bottom = 8.dp))
    }
}

/** Second line of a place in lists: its street and house, or its queue. */
@Composable
internal fun placeSubtitle(place: Place): String {
    val group = place.knownGroup?.removePrefix("GPV")
    return when {
        place.byGroup && group != null -> stringResource(R.string.group_in_use, group)
        !place.byGroup && place.street.isNotBlank() -> {
            val address = place.street + if (place.house.isNotBlank()) ", " + place.house else ""
            if (group != null) address + " · " + group else address
        }
        else -> stringResource(R.string.place_not_configured)
    }
}

@Composable
internal fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
internal fun RadioRow(title: String, description: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The whole row is the click target, so the button itself takes no clicks.
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The reminders for one kind of change as a compact row: its label and what is on ("1 h, 30 min, at the moment"
 * or "Off"); tapping it opens a popup with the four checkboxes.
 */
@Composable
internal fun RemindersRow(
    label: String,
    lead60: Boolean, lead30: Boolean, lead15: Boolean, atChange: Boolean,
    onLead60: (Boolean) -> Unit, onLead30: (Boolean) -> Unit, onLead15: (Boolean) -> Unit, onAtChange: (Boolean) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val summary = listOfNotNull(
        stringResource(R.string.hours_short, 1).takeIf { lead60 },
        stringResource(R.string.minutes_short, 30).takeIf { lead30 },
        stringResource(R.string.minutes_short, 15).takeIf { lead15 },
        stringResource(R.string.at_change_short).takeIf { atChange },
    ).joinToString(", ").ifEmpty { stringResource(R.string.remind_none) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.DropdownList) { open = true }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("▾", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                Column {
                    CheckRow(stringResource(R.string.lead_60), lead60, onLead60)
                    CheckRow(stringResource(R.string.lead_30), lead30, onLead30)
                    CheckRow(stringResource(R.string.lead_15), lead15, onLead15)
                    CheckRow(stringResource(R.string.at_change), atChange, onAtChange)
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.dialog_done)) } },
        )
    }
}

/** One option of a [ChoiceRow]. */
internal class Choice<T>(val key: T, val title: String, val description: String = "")

/**
 * A setting with several options, kept compact: one row with the current value; tapping it opens a popup
 * with all the options, and picking one closes it.
 */
@Composable
internal fun <T> ChoiceRow(dialogTitle: String, options: List<Choice<T>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.key == selected }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.DropdownList) { open = true }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(current?.title.orEmpty(), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text("▾", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(dialogTitle) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    for (option in options) {
                        RadioRow(
                            title = option.title,
                            description = option.description,
                            selected = option.key == selected,
                            onSelect = {
                                open = false
                                onSelect(option.key)
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The twelve queues in rows of four. */
@Composable
internal fun GroupPicker(selected: String, onSelect: (String) -> Unit) {
    val ctx = LocalContext.current
    // The queues DTEK has now (they change from time to time); the usual twelve until a schedule is downloaded.
    val groups = remember(selected) {
        (Prefs.knownGroups(ctx).ifEmpty { ALL_GROUPS } + listOfNotNull(GroupUtil.normalizeGroup(selected)))
            .distinct().sortedWith(GroupUtil.ORDER)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.pick_group), style = MaterialTheme.typography.titleSmall)
        groups.chunked(4).forEach { rowGroups ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                rowGroups.forEach { id ->
                    FilterChip(
                        selected = selected == id,
                        onClick = { onSelect(id) },
                        label = { Text(id.removePrefix("GPV")) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label)
    }
}

internal fun requestPinWidget(ctx: Context) {
    val manager = AppWidgetManager.getInstance(ctx)
    if (manager.isRequestPinAppWidgetSupported) {
        manager.requestPinAppWidget(ComponentName(ctx, ScheduleWidgetReceiver::class.java), null, null)
    }
}
