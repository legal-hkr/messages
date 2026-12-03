@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import sh.hnet.messages.R
import sh.hnet.messages.model.Schedule
import sh.hnet.messages.ui.components.DialogConfirmButton
import sh.hnet.messages.ui.components.DialogDismissButton

/** A scheduled time as the chip, the bubble and the Scheduled page say it: "pon., 30 lis, 08:00" (weekday, date, time in the phone's 12/24-hour format). */
fun scheduledTime(context: android.content.Context, at: Long): String =
    DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)

/**
 * Send's schedule menu (SPEC §5.13, SPEC-part-counter §4.4): the exact count of what Send sends in its header ([header]), then Tomorrow, 8:00, the next working day, 8:00 when that isn't tomorrow, and Pick date and time (Calendar's date and time dialogs; a time gone says so).
 */
@Composable
fun ScheduleMenu(expanded: Boolean, header: String, onDismiss: () -> Unit, onChoose: (Long) -> Unit, onPast: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickedDate by rememberSaveable { mutableStateOf<Long?>(null) }
    val now = remember(expanded) { ZonedDateTime.now() }
    val time = { at: ZonedDateTime -> DateFormat.getTimeFormat(context).format(java.util.Date(at.toInstant().toEpochMilli())) }
    val tomorrow = Schedule.tomorrow(now)
    val working = Schedule.nextWorkingDay(now)
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss) {
        Text(header, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        val items = buildList {
            add(Triple(R.drawable.ic_schedule, stringResource(R.string.label_schedule_tomorrow, time(tomorrow))) { onChoose(tomorrow.toInstant().toEpochMilli()) })
            working?.let { day ->
                val name = day.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
                add(Triple(R.drawable.ic_schedule, stringResource(R.string.label_schedule_day, name, time(day))) { onChoose(day.toInstant().toEpochMilli()) })
            }
            add(Triple(R.drawable.ic_edit_calendar, stringResource(R.string.label_schedule_pick)) { pickingDate = true })
        }
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
            items.forEachIndexed { index, (icon, label, action) ->
                DropdownMenuItem(
                    text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(index, items.size).shape,
                    onClick = {
                        onDismiss()
                        action()
                    },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
    if (pickingDate) {
        // The picker counts in UTC days (Calendar's); no day before today
        val today = LocalDate.now()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = today.plusDays(1).toEpochDay() * DAY_MILLIS,
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = Math.floorDiv(utcTimeMillis, DAY_MILLIS) >= today.toEpochDay()
                override fun isSelectableYear(year: Int) = year >= today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                DialogConfirmButton(enabled = picker.selectedDateMillis != null, onClick = {
                    pickingDate = false
                    pickedDate = picker.selectedDateMillis?.let { Math.floorDiv(it, DAY_MILLIS) }
                }) { Text(stringResource(R.string.button_next)) }
            },
            dismissButton = { DialogDismissButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.button_cancel)) } },
        ) {
            DatePicker(picker)
        }
    }
    pickedDate?.let { day ->
        val picker = rememberTimePickerState(initialHour = 8, initialMinute = 0, is24Hour = DateFormat.is24HourFormat(context))
        var input by rememberSaveable { mutableStateOf(false) }
        val mode = if (input) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker
        TimePickerDialog(
            onDismissRequest = { pickedDate = null },
            confirmButton = {
                DialogConfirmButton(onClick = {
                    pickedDate = null
                    val at = Schedule.pick(LocalDate.ofEpochDay(day), LocalTime.of(picker.hour, picker.minute), ZoneId.systemDefault(), System.currentTimeMillis())
                    if (at == null) onPast() else onChoose(at)
                }) { Text(stringResource(R.string.button_schedule)) }
            },
            dismissButton = { DialogDismissButton(onClick = { pickedDate = null }) { Text(stringResource(R.string.button_cancel)) } },
            title = { TimePickerDialogDefaults.Title(displayMode = mode) },
            modeToggleButton = { TimePickerDialogDefaults.DisplayModeToggle(onDisplayModeChange = { input = !input }, displayMode = mode) },
        ) {
            if (input) TimeInput(picker) else TimePicker(picker)
        }
    }
}

/** The time chosen, above the field (SPEC §5.13): `schedule_send`, "pon., 30 lis, 08:00", × takes it away (Send sends now again). */
@Composable
fun ScheduleChip(at: Long, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    InputChip(
        selected = false,
        onClick = onRemove,
        label = { Text(scheduledTime(context, at), maxLines = 1) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_schedule_send), contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize)) },
        trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.content_description_remove_schedule), modifier = Modifier.size(InputChipDefaults.IconSize)) },
        modifier = modifier,
    )
}

private const val DAY_MILLIS = 86_400_000L

/**
 * A scheduled message at the conversation's end (SPEC §4.1, §5.13): on the sent side, 20 dp corners, `surface` with a 1 dp `outline` border, its text (or its attachments' count), and under it `schedule_send` "Scheduled: Mon 8:00"; a tap opens Edit, Send now and Cancel (error).
 */
@Composable
fun ScheduledBubble(entry: sh.hnet.messages.data.Scheduled, maxWidth: androidx.compose.ui.unit.Dp, onEdit: () -> Unit, onSendNow: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val attachments = remember(entry.attachments) { runCatching { kotlinx.serialization.json.Json.decodeFromString<List<sh.hnet.messages.model.OutgoingAttachment>>(entry.attachments) }.getOrNull().orEmpty() }
    androidx.compose.foundation.layout.Column(
        horizontalAlignment = androidx.compose.ui.Alignment.End,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
    ) {
        androidx.compose.foundation.layout.Box {
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                color = colors.surface,
                contentColor = colors.onSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.outline),
                onClick = { open = true },
                modifier = Modifier.widthIn(max = maxWidth),
            ) {
                androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                    entry.subject?.let { Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
                    if (entry.text.isNotBlank()) Text(entry.text, style = MaterialTheme.typography.bodyLarge)
                    if (attachments.isNotEmpty()) Text(stringResource(R.string.label_attachments_count, attachments.size), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            val items = listOf(
                Triple(R.drawable.ic_edit_calendar, R.string.menu_edit, onEdit),
                Triple(R.drawable.ic_send, R.string.menu_send_now, onSendNow),
                Triple(R.drawable.ic_delete, R.string.menu_cancel_scheduled, onCancel),
            )
            DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                    items.forEachIndexed { index, (icon, label, action) ->
                        val error = index == items.lastIndex
                        DropdownMenuItem(
                            text = { Text(stringResource(label), color = if (error) colors.error else androidx.compose.ui.graphics.Color.Unspecified) },
                            leadingIcon = { Icon(painterResource(icon), contentDescription = null, tint = if (error) colors.error else androidx.compose.material3.LocalContentColor.current, modifier = Modifier.size(20.dp)) },
                            shape = MenuDefaults.itemShape(index, items.size).shape,
                            onClick = {
                                open = false
                                action()
                            },
                        )
                    }
                }
            }
        }
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 2.dp)) {
            Icon(painterResource(R.drawable.ic_schedule_send), contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
            Text(stringResource(R.string.label_scheduled_for, scheduledTime(context, entry.at)), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}
