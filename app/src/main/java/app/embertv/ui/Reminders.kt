package app.embertv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.embertv.data.Match
import app.embertv.data.Reminder

/** Something you asked to be reminded about: a programme from the guide, or a game's kick-off. */
private class Reminded(val key: String, val title: String, val detail: String, val at: Long, val programme: Reminder?, val game: Match?)

private fun reminded(vm: AppViewModel, now: Long): List<Reminded> {
    val programmes = vm.reminders.filter { it.end > now }.map { r ->
        Reminded(r.key, r.title, "${formatDay(r.start, now)}, ${formatClock(r.start)}  ·  ${channelParts(r.channelName).first}", r.start, r, null)
    }
    val games = vm.remindedGames().map { m ->
        val at = m.kickoff / 1000
        Reminded("match:${m.id}", "${m.home.shortName} v ${m.away.shortName}", "${formatDay(at, now)}, ${formatClock(at)}  ·  ${m.league.name}", at, null, m)
    }
    return (programmes + games).sortedBy { it.at }
}

/** How many reminders are set, for Settings. */
fun reminderCount(vm: AppViewModel, now: Long): Int = reminded(vm, now).size

/** Settings → Reminders: everything you've asked to be reminded about, soonest first. Pick one to cancel it. */
@Composable
fun RemindersDialog(vm: AppViewModel, onDone: () -> Unit) {
    val isTv = LocalIsTv.current
    val now = LocalNow.current
    var picked by remember { mutableStateOf<Reminded?>(null) }
    val p = picked
    if (p != null) {
        ReminderSheet(vm, p) { picked = null }
        return
    }
    val all = reminded(vm, now)
    Dialog(onDismissRequest = onDone) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(if (isTv) 560.dp else 440.dp)
                .heightIn(max = if (isTv) 500.dp else 640.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(if (isTv) 24.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle("Reminders", subtitle = when {
                all.isEmpty() -> null
                vm.alertsWhenClosed() -> "You'll be told even when Streammania is closed"
                else -> "They pop up while Streammania is open"
            })
            Spacer(Modifier.height(16.dp))
            if (all.isEmpty()) {
                Text(
                    "Nothing set yet. Pick a later programme in the TV guide and choose Remind me.",
                    style = Txt.Body,
                    color = Ember.Dim,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(380.dp),
                )
                Spacer(Modifier.height(20.dp))
            } else {
                LazyColumn(
                    Modifier.width(420.dp).weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    itemsIndexed(all, key = { _, r -> r.key }) { i, r ->
                        SheetOption(
                            r.title,
                            focusKey = "reminders:${r.key}",
                            subtitle = r.detail,
                            autoFocus = isTv && i == 0,
                            trailing = { dark -> Icon(EmberIcons.Bell, contentDescription = null, tint = if (dark) Color.Black else Ember.Dim, modifier = Modifier.size(18.dp)) },
                        ) { picked = r }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            Column(Modifier.width(420.dp)) {
                SheetOption("Done", focusKey = "reminders:done", autoFocus = isTv && all.isEmpty(), primary = true, onClick = onDone)
            }
        }
    }
}

/** One reminder: cancel it, or go to the channel (or find the game) now. */
@Composable
private fun ReminderSheet(vm: AppViewModel, r: Reminded, onDone: () -> Unit) {
    val isTv = LocalIsTv.current
    Dialog(onDismissRequest = onDone) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(if (isTv) 520.dp else 440.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(if (isTv) 24.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle(r.title, eyebrow = "Reminder", subtitle = r.detail)
            Spacer(Modifier.height(24.dp))
            Column(Modifier.width(if (isTv) 340.dp else 400.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetOption("Cancel reminder", focusKey = "reminder1:cancel", autoFocus = isTv, primary = true) {
                    r.programme?.let { vm.removeReminder(it) }
                    r.game?.let { vm.toggleMatchReminder(it) }
                    onDone()
                }
                SheetOption(if (r.game != null) "Where's it on?" else "Watch channel now", focusKey = "reminder1:watch") {
                    onDone()
                    r.programme?.let { vm.watchReminder(it) }
                    r.game?.let { vm.findingMatch = it }
                }
                SheetOption("Close", focusKey = "reminder1:close", onClick = onDone)
            }
        }
    }
}

/** The same sheet for a programme picked on Home's Your Reminders row. */
@Composable
fun ProgrammeReminderSheet(vm: AppViewModel, r: Reminder, onDone: () -> Unit) {
    val now = LocalNow.current
    ReminderSheet(
        vm,
        Reminded(r.key, r.title, "${formatDay(r.start, now)}, ${formatClock(r.start)}  ·  ${channelParts(r.channelName).first}", r.start, r, null),
        onDone,
    )
}
