package app.embertv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.embertv.data.ContentType
import app.embertv.data.DEFAULT_USER_AGENT
import android.view.KeyEvent as AndroidKeyEvent

/** The sections of Settings, in order. */
enum class SettingsPage(val title: String, val icon: ImageVector) {
    ACCOUNT("Account", EmberIcons.Person),
    HOME("Home", EmberIcons.Home),
    LOOK("Look", EmberIcons.Sliders),
    CHANNELS("Channels & guide", EmberIcons.Guide),
    PLAYING("Playing", EmberIcons.Play),
    SPORT("Sport", EmberIcons.Football),
    REMINDERS("Reminders", EmberIcons.Bell),
    DEVICES("Phones & TVs", EmberIcons.Remote),
    HELP("Help & updates", EmberIcons.Help),
}

/** The pop-ups Settings can open over itself. */
private enum class SettingsSheet {
    SIGN_OUT, UNPAIR, CATEGORIES, CHANNELS, REMINDERS, LEAGUES, ARRANGE, BACKDROP, AUDIO, TEAMS, OTHER_TVS, PLAYER, TMDB,
    BANNER, WEATHER, CLOCK, START_ON, TEXT_SIZE, SCREENSAVER, QUALITY, PICTURE, HDR, DIRECTION,
}

/**
 * Settings, in sections as Apple does it. On a TV they're down the left, and what's highlighted
 * shows on the right; on a phone each opens as a page. [entry] is where Down from the menu lands.
 */
@Composable
fun SettingsSection(vm: AppViewModel, entry: FocusRequester? = null) {
    var sheet by remember { mutableStateOf<SettingsSheet?>(null) }
    if (LocalIsTv.current) TvSettings(vm, entry ?: remember { FocusRequester() }) { sheet = it }
    else PhoneSettings(vm) { sheet = it }
    sheet?.let { s -> SettingsSheets(vm, s) { sheet = null } }
}

// ---------------- TV ----------------

@Composable
private fun TvSettings(vm: AppViewModel, entry: FocusRequester, open: (SettingsSheet) -> Unit) {
    val page = vm.settingsSection
    val panel = remember { FocusRequester() }
    var inPanel by remember { mutableStateOf(false) }
    // Back from an option goes to its section, then up to the menu.
    BackHandler(enabled = inPanel) { runCatching { entry.requestFocus() } }
    Row(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 8.dp, bottom = 20.dp)) {
        Column(
            Modifier
                .width(272.dp)
                .glassSurface(RoundedCornerShape(24.dp), Color(0x12FFFFFF))
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_RIGHT) {
                        // Always into this section's options, from the top.
                        runCatching { panel.requestFocus() }
                        true
                    } else {
                        false
                    }
                }
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for (s in SettingsPage.values()) {
                val chosen = s == page
                FocusBox(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
                    focusKey = "settings:${s.name}",
                    shape = RoundedCornerShape(16.dp),
                    focusedScale = 1f,
                    color = if (chosen) Color(0x24FFFFFF) else Color.Transparent,
                    focusedColor = Color.White,
                    glassEdge = false,
                    requester = if (chosen) entry else null,
                    onFocusChange = { if (it) vm.settingsSection = s },
                    onClick = { runCatching { panel.requestFocus() } },
                ) { focused ->
                    val tint = if (focused) Color.Black else Ember.Text
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(s.icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(13.dp))
                        Text(
                            s.title,
                            style = Txt.Label.copy(fontSize = 16.tsp, fontWeight = if (focused || chosen) FontWeight.SemiBold else FontWeight.Medium),
                            color = tint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (s == SettingsPage.HELP && vm.updateAvailable != null) NewDot()
                    }
                }
            }
        }
        Spacer(Modifier.width(32.dp))
        // Each section starts from its own top.
        key(page) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .onFocusChanged { inPanel = it.hasFocus }
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_LEFT) {
                            runCatching { entry.requestFocus() }
                            true
                        } else {
                            false
                        }
                    }
                    .focusRequester(panel)
                    .focusGroup()
                    .verticalScroll(rememberScrollState())
                    // Room for the highlighted row, which is a little bigger.
                    .padding(horizontal = 10.dp),
            ) {
                Column(Modifier.widthIn(max = 580.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(page.title, style = Txt.Title, modifier = Modifier.padding(start = 10.dp, top = 4.dp))
                    SettingsPageRows(vm, page, open)
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

/** A small white dot: something new here. */
@Composable
private fun NewDot() {
    Box(Modifier.size(8.dp).clip(CircleShape).background(Ember.Live))
}

// ---------------- Phone ----------------

@Composable
private fun PhoneSettings(vm: AppViewModel, open: (SettingsSheet) -> Unit) {
    val pad = LocalContentPadding.current
    BackHandler(enabled = vm.settingsPage != null) { vm.settingsPage = null }
    DisposableEffect(Unit) { onDispose { vm.settingsPage = null } }
    AnimatedContent(
        targetState = vm.settingsPage,
        transitionSpec = {
            // As on iPhone: a section slides in from the right, and back out the same way.
            if (targetState != null) (slideInHorizontally { it } + fadeIn()) togetherWith (slideOutHorizontally { -it / 4 } + fadeOut())
            else (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { it } + fadeOut())
        },
        label = "settings",
    ) { page ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 16.dp, bottom = pad.calculateBottomPadding() + 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (page != null) {
                SettingsPageRows(vm, page, open)
            } else {
                SettingsPanel { PageRow(vm, SettingsPage.ACCOUNT, vm.account?.username) }
                SettingsPanel { for (s in SettingsPage.values()) if (s != SettingsPage.ACCOUNT) PageRow(vm, s, null) }
            }
        }
    }
}

@Composable
private fun PageRow(vm: AppViewModel, page: SettingsPage, about: String?) {
    FocusBox(
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        focusKey = "settings:${page.name}",
        shape = RoundedCornerShape(16.dp),
        focusedScale = 1f,
        color = Color.Transparent,
        focusedColor = Color.White,
        glassEdge = false,
        pressScale = 1f,
        onClick = { vm.settingsPage = page },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).glassSurface(RoundedCornerShape(9.dp), Color(0x24FFFFFF)), contentAlignment = Alignment.Center) {
                Icon(page.icon, contentDescription = null, tint = Ember.Text, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(page.title, style = Txt.Label.copy(fontWeight = FontWeight.Medium), color = Ember.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!about.isNullOrBlank()) Text(about, style = Txt.Caption, color = Ember.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (page == SettingsPage.HELP && vm.updateAvailable != null) {
                NewDot()
                Spacer(Modifier.width(8.dp))
            }
            Icon(EmberIcons.ChevronRight, contentDescription = null, tint = Ember.Faint, modifier = Modifier.size(16.dp))
        }
    }
}

// ---------------- What's in each section ----------------

private fun onOff(on: Boolean) = if (on) "On" else "Off"

private fun qualityLabel(q: String) = when (q) {
    "best" -> "Best available"
    "FHD" -> "Full HD"
    "HD" -> "HD"
    else -> "Ask each time"
}

private fun screensaverLabel(minutes: Int) = if (minutes == 0) "Off" else "After $minutes min"

@Composable
private fun SettingsPageRows(vm: AppViewModel, page: SettingsPage, open: (SettingsSheet) -> Unit) {
    val kids = vm.profile?.kids == true
    val isTv = LocalIsTv.current
    val device = if (isTv) "TV" else "phone"
    when (page) {
        SettingsPage.ACCOUNT -> {
            AccountCard(vm)
            // Kids profiles can't sign the whole device out.
            if (!kids) SettingsPanel {
                SettingRow(
                    "Movie details (TMDB)",
                    if (vm.tmdbKey.isBlank()) "Off" else "Connected",
                    "Cast photos, trailers and suggestions",
                    focusKey = "set:tmdb",
                ) { open(SettingsSheet.TMDB) }
                SettingRow("Sign out", "", "Removes your login from this $device", focusKey = "set:signout") { open(SettingsSheet.SIGN_OUT) }
            }
        }

        SettingsPage.HOME -> SettingsPanel {
            SettingRow(
                "Top of Home",
                BannerModes.name(vm.bannerMode),
                "Clock and weather, your teams, what you were watching, or holiday movies",
                focusKey = "set:banner",
            ) { open(SettingsSheet.BANNER) }
            if (!kids) {
                val shownRows = HOME_ROWS.count { it.first !in vm.homeHidden }
                SettingRow(
                    "Arrange Home",
                    if (shownRows == HOME_ROWS.size) "All rows" else "$shownRows of ${HOME_ROWS.size} rows",
                    "Which rows Home shows, and their order",
                    focusKey = "set:arrange",
                ) { open(SettingsSheet.ARRANGE) }
                SettingRow(
                    "Weather",
                    vm.weatherPlace?.name ?: "Not set",
                    "Your town, for the clock and the screensaver",
                    focusKey = "set:weather",
                ) { open(SettingsSheet.WEATHER) }
            }
            SettingRow(
                "Clock background",
                if (vm.clockTheme == ClockTheme.AUTO) "Automatic" else vm.clockTheme.title,
                "Christmas, New Year, autumn, or with the weather",
                focusKey = "set:clocktheme",
            ) { open(SettingsSheet.CLOCK) }
            if (isTv) {
                SettingRow(
                    "Artwork behind Home",
                    vm.homeArtwork,
                    "Home's background fades to the movie or series you're on",
                    focusKey = "set:homeart",
                ) { vm.toggleHomeArtwork() }
            }
            SettingRow(
                "When the app opens",
                vm.startOnLabel(),
                "Start on Home, your last channel or the TV guide",
                focusKey = "set:starton",
            ) { open(SettingsSheet.START_ON) }
        }

        SettingsPage.LOOK -> SettingsPanel {
            SettingRow("Background", Ember.backdrop.name, "The colour behind everything", focusKey = "set:backdrop") { open(SettingsSheet.BACKDROP) }
            SettingRow(
                "Text size",
                vm.textSizeLabel,
                if (isTv) "Bigger is easier to read from across the room" else "Bigger is easier to read",
                focusKey = "set:textsize",
            ) { open(SettingsSheet.TEXT_SIZE) }
            if (isTv) {
                SettingRow(
                    "Screensaver",
                    screensaverLabel(vm.screensaverMinutes),
                    "Movie and series artwork with the clock and weather, when the remote is left alone",
                    focusKey = "set:screensaver",
                ) { open(SettingsSheet.SCREENSAVER) }
                SettingRow(
                    "Remote hints",
                    HintsSetting.show,
                    "The little OK, arrow and Back guides on screen",
                    focusKey = "set:hints",
                ) { vm.toggleHints() }
            } else {
                SettingRow(
                    "Screen direction",
                    vm.screenDirectionLabel,
                    "Sideways shows more of the TV guide and the rows on Home",
                    focusKey = "set:direction",
                ) { open(SettingsSheet.DIRECTION) }
            }
        }

        SettingsPage.CHANNELS -> SettingsPanel {
            val p = vm.profile
            if (!kids) {
                val favChannels = vm.favourites.count { it.type == ContentType.LIVE }
                val hiddenCount = vm.hiddenChannels.size
                SettingRow(
                    "Channels",
                    listOfNotNull(
                        if (favChannels > 0) "$favChannels favourites" else null,
                        if (hiddenCount > 0) "$hiddenCount hidden" else null,
                    ).joinToString(" · ").ifEmpty { "All shown" },
                    "Order your favourites, hide ones you never watch",
                    focusKey = "set:channels",
                ) { open(SettingsSheet.CHANNELS) }
            }
            if (!kids && p != null) {
                val hidden = vm.categoryRules(p).keys.size
                SettingRow(
                    "Categories",
                    if (hidden == 0) "All shown" else "$hidden hidden",
                    "Hide categories you never watch",
                    focusKey = "set:categories",
                ) { open(SettingsSheet.CATEGORIES) }
            }
            SettingRow(
                "Show each channel once",
                vm.channelsOnce,
                if (vm.channelsOnce) "FHD, HD and SD copies show as one channel" else "Every copy your provider lists is shown",
                focusKey = "set:channelsonce",
            ) { vm.toggleChannelsOnce() }
            if (isTv) {
                SettingRow(
                    "Guide and channel list",
                    if (vm.compactLists) "Compact" else "Comfortable",
                    if (vm.compactLists) "More channels on screen" else "Bigger rows, with times on each programme",
                    focusKey = "set:compact",
                ) { vm.toggleCompactLists() }
                SettingRow(
                    "Live preview",
                    vm.livePreview,
                    "A small muted picture of the highlighted channel",
                    focusKey = "set:preview",
                ) { vm.toggleLivePreview() }
            }
            SettingRow(
                if (isTv) "Channel up / down" else "Channel swipe",
                if (vm.invertZap) "Previous" else "Next",
                if (isTv) (if (vm.invertZap) "Up goes to the previous channel" else "Up goes to the next channel")
                else (if (vm.invertZap) "Swipe down for the next channel" else "Swipe up for the next channel"),
                focusKey = "set:zap",
            ) { vm.toggleInvertZap() }
        }

        SettingsPage.PLAYING -> {
            SettingsPanel {
                SettingRow(
                    "Quality to play",
                    qualityLabel(vm.qualityChoice),
                    "For movies, shows and channels that come in more than one",
                    focusKey = "set:quality",
                ) { open(SettingsSheet.QUALITY) }
                if (vm.channelsOnce && vm.qualityChoice == "ask") {
                    SettingRow(
                        "Remember quality per channel",
                        vm.rememberChannelQuality,
                        if (vm.rememberChannelQuality) "Channels open in the quality you last picked. Turn off to forget"
                        else "Ask every time, even for channels you've picked before",
                        focusKey = "set:rememberquality",
                    ) { vm.toggleRememberChannelQuality() }
                }
                SettingRow(
                    "Play next episode automatically",
                    vm.autoplayNext,
                    if (vm.autoplayNext) "Up Next counts down, then plays the next one" else "Stops at the end of each episode",
                    focusKey = "set:autoplay",
                ) { vm.toggleAutoplayNext() }
                SettingRow(
                    "Audio & subtitles",
                    listOf(
                        if (vm.audioLanguage.isEmpty()) "Default audio" else "English audio",
                        if (vm.subtitleMode == "off") "subtitles off" else "English subtitles",
                    ).joinToString(" · "),
                    "What to pick when a stream has a choice",
                    focusKey = "set:audiosubs",
                ) { open(SettingsSheet.AUDIO) }
                SettingRow(
                    "Pause & rewind live TV",
                    vm.timeshiftOn,
                    "Uses your provider's catch-up, on channels that have it",
                    focusKey = "set:timeshift",
                ) { vm.toggleTimeshift() }
            }
            SettingsHeader("Picture")
            SettingsPanel {
                SettingRow(
                    "Picture zoom",
                    vm.pictureModeLabel,
                    if (isTv) "Fills the screen on channels with black bars" else "Fills the screen on channels with black bars. Pinch to change it too",
                    focusKey = "set:picture",
                ) { open(SettingsSheet.PICTURE) }
                if (isTv) {
                    SettingRow(
                        "4K picture",
                        vm.hdrHintLabel,
                        "For 4K that looks too dark or too bright",
                        focusKey = "set:hdr",
                    ) { open(SettingsSheet.HDR) }
                    SettingRow(
                        "Match frame rate",
                        vm.matchFrameRate,
                        "Movies and series switch to 24Hz. The screen may blink",
                        focusKey = "set:afr",
                    ) { vm.toggleMatchFrameRate() }
                }
            }
        }

        SettingsPage.SPORT -> SettingsPanel {
            SettingRow(
                "My teams",
                if (vm.followedTeams.isEmpty()) "None" else vm.followedTeams.joinToString(", ") { it.shortName },
                "Goal alerts, and their games on Home",
                focusKey = "set:teams",
            ) { open(SettingsSheet.TEAMS) }
            if (!kids) {
                SettingRow(
                    "Live sport on Home",
                    vm.sportOnHome,
                    "Football on now across your channels, with the score",
                    focusKey = "set:sport",
                ) { vm.toggleSportOnHome() }
                if (vm.sportOnHome) {
                    val names = app.embertv.data.LEAGUES.filter { it.code in vm.sportLeagues }.map { it.name }
                    SettingRow(
                        "My leagues",
                        when {
                            names.isEmpty() -> "None chosen"
                            names.size <= 2 -> names.joinToString(", ")
                            else -> "${names.take(2).joinToString(", ")} + ${names.size - 2}"
                        },
                        "Shown first" + if (vm.sportOthers) ", then other leagues" else " (others hidden)",
                        focusKey = "set:leagues",
                    ) { open(SettingsSheet.LEAGUES) }
                }
            }
        }

        SettingsPage.REMINDERS -> SettingsPanel {
            val total = reminderCount(vm, LocalNow.current)
            SettingRow(
                "Your reminders",
                if (total == 0) "None" else "$total set",
                "See what you've asked to be reminded about, or cancel one",
                focusKey = "set:reminders",
            ) { open(SettingsSheet.REMINDERS) }
            if (vm.followedTeams.isNotEmpty()) {
                SettingRow(
                    "Kick-off reminders",
                    vm.kickoffReminders,
                    "Asks if you want to watch five minutes before your team plays",
                    focusKey = "set:kickoff",
                ) { vm.toggleKickoffReminders() }
            }
            // Turned on, but the device itself says no: that's neither on nor off.
            if (vm.closedAlerts && !vm.alertsWhenClosed()) {
                SettingRow(
                    "When Streammania is closed",
                    "Not allowed",
                    "Notifications are turned off for Streammania on this $device",
                    focusKey = "set:closedalerts",
                ) { vm.toggleClosedAlerts() }
            } else {
                SettingRow(
                    "When Streammania is closed",
                    vm.closedAlerts,
                    "Shows a notification for programmes and kick-offs",
                    focusKey = "set:closedalerts",
                ) { vm.toggleClosedAlerts() }
            }
        }

        SettingsPage.DEVICES -> SettingsPanel {
            if (isTv) {
                SettingRow(
                    "Other TVs",
                    vm.pairedTvs.firstOrNull()?.let { if (vm.pairedTvs.size == 1) "Linked with ${it.tv.name}" else "${vm.pairedTvs.size} linked" } ?: "None",
                    "Share Continue Watching with another Fire TV at home",
                    focusKey = "set:othertvs",
                ) { open(SettingsSheet.OTHER_TVS) }
                if (!kids) {
                    val phones = vm.pairedPhoneCount
                    SettingRow(
                        "Phones that can control this TV",
                        if (phones == 0) "None yet" else "$phones paired",
                        if (phones == 0) "On your phone, tap the TV button on Home" else "Select to unpair them",
                        focusKey = "set:phones",
                    ) { if (phones > 0) open(SettingsSheet.UNPAIR) else vm.notify("No phones are paired yet") }
                }
            } else {
                SettingRow(
                    "Play on TV",
                    vm.castTarget?.tv?.name?.let { "On $it" } ?: "Choose a TV",
                    "Send what you pick to Streammania on your TV",
                    focusKey = "set:cast",
                ) { vm.showCastSheet = true }
            }
        }

        SettingsPage.HELP -> {
            SettingsPanel {
                val waiting = vm.updateAvailable
                SettingRow(
                    if (waiting != null) "Update available" else "Check for updates",
                    if (waiting != null) "New: ${waiting.versionName}" else "Version ${app.embertv.BuildConfig.VERSION_NAME}",
                    if (waiting != null) "Select to see what's new and install" else "Updates install straight from the app",
                    focusKey = "set:update",
                ) { vm.checkForUpdates(manual = true) }
                SettingRow("Refresh everything now", "", "Movies and series also update by themselves", focusKey = "set:refresh") {
                    vm.reload()
                    vm.refreshAccountInfo()
                    vm.notify("Refreshing from your provider…")
                }
            }
            SettingsHeader("If something won't play")
            SettingsPanel {
                SettingRow(
                    "Rescue stalling channels",
                    vm.autoRescue,
                    "If a channel freezes or won't start, switch to another quality of it by itself",
                    focusKey = "set:rescue",
                ) { vm.toggleAutoRescue() }
                if (!kids) {
                    SettingRow(
                        "Stream format",
                        if (vm.streamFormat == "m3u8") "HLS (.m3u8)" else "MPEG-TS (.ts)",
                        "Switch if channels buffer or won't start",
                        focusKey = "set:format",
                    ) { vm.toggleStreamFormat() }
                    SettingRow(
                        "Player identity",
                        if (vm.userAgent == DEFAULT_USER_AGENT) "Streammania" else "VLC compatible",
                        "Some providers only accept certain players",
                        focusKey = "set:ua",
                    ) { vm.toggleUserAgent() }
                    SettingRow("Video player", vm.externalPlayerName(), "Play in VLC or another app instead", focusKey = "set:player") { open(SettingsSheet.PLAYER) }
                }
            }
        }
    }
}

@Composable
private fun AccountCard(vm: AppViewModel) {
    val account = vm.account
    val info = vm.accountInfo
    Column(
        Modifier
            .fillMaxWidth()
            .glassSurface(RoundedCornerShape(22.dp), Color(0x0FFFFFFF))
            .padding(horizontal = if (LocalIsTv.current) 26.dp else 20.dp, vertical = 18.dp)
    ) {
        InfoLine("Server", account?.server?.removePrefix("http://")?.removePrefix("https://") ?: "–")
        InfoLine("Username", account?.username ?: "–")
        InfoLine("Status", info?.status ?: "Checking…")
        InfoLine(
            "Expires",
            when {
                info == null -> "–"
                info.expiry == null -> "Never"
                else -> formatDate(info.expiry)
            },
        )
        InfoLine(
            "Connections",
            if (info == null) "–" else "${info.activeConnections.ifEmpty { "0" }} of ${info.maxConnections.ifEmpty { "?" }} in use",
        )
        InfoLine("Streammania", "Version ${app.embertv.BuildConfig.VERSION_NAME}")
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, style = Txt.Label, color = Ember.Dim, modifier = Modifier.width(124.dp * Txt.scale))
        Text(value, style = Txt.Label, color = Ember.Text, maxLines = 2)
    }
}

@Composable
private fun SettingsHeader(text: String) {
    Text(
        text.uppercase(),
        style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp),
        color = Ember.Dim,
        modifier = Modifier.padding(start = 10.dp, top = 12.dp),
    )
}

/** Apple-style grouped settings: rows together on one frosted panel. */
@Composable
private fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) {
    if (!LocalIsTv.current) {
        LinedColumn(Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(22.dp), Color(0x0FFFFFFF)), content = content)
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .glassSurface(RoundedCornerShape(22.dp), Color(0x0FFFFFFF))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

/** One that's on or off: a switch on a phone, "On" or "Off" on a TV. */
@Composable
private fun SettingRow(title: String, on: Boolean, hint: String?, focusKey: String, onClick: () -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    val isTv = LocalIsTv.current
    SettingRow(title, onOff(on), hint, focusKey, switch = on) {
        if (!isTv) switchTick(view)
        onClick()
    }
}

@Composable
private fun SettingRow(title: String, value: String, hint: String?, focusKey: String, switch: Boolean? = null, onClick: () -> Unit) {
    val isTv = LocalIsTv.current
    FocusBox(
        modifier = if (isTv) {
            // Grows with bigger text, rather than cutting the explanation off.
            Modifier.fillMaxWidth().heightIn(min = if (hint != null) 70.dp else 58.dp)
        } else {
            Modifier.fillMaxWidth().heightIn(min = 58.dp)
        },
        focusKey = focusKey,
        focusedScale = 1.03f,
        // Rows sit on their group's frosted panel, so each is only faintly tinted (not at all on phones, like iOS).
        color = if (isTv) Color(0x08FFFFFF) else Color.Transparent,
        focusedColor = Color.White,
        glassEdge = false,
        shape = RoundedCornerShape(16.dp),
        // A phone's row lightens under your finger, as in iPhone Settings, rather than shrinking.
        pressScale = if (isTv) 0.96f else 1f,
        onClick = onClick,
    ) { focused ->
        if (isTv) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (hint != null) 70.dp else 58.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = Txt.Label, color = if (focused) Color.Black else Ember.Text)
                    if (hint != null) {
                        Text(hint, style = Txt.Caption, color = if (focused) Color(0xFF55555C) else Ember.Faint)
                    }
                }
                if (value.isNotEmpty()) {
                    Spacer(Modifier.width(16.dp))
                    Text(value, style = Txt.Label, color = if (focused) Color(0xFF333338) else Ember.Dim)
                }
            }
        } else {
            // iOS Settings: the title on the left, its value in grey on the right with a chevron,
            // and the explanation small underneath.
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = Txt.Label.copy(fontWeight = FontWeight.Medium), color = Ember.Text)
                    if (hint != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(hint, style = Txt.Caption, color = Ember.Faint)
                    }
                }
                if (switch != null) {
                    Spacer(Modifier.width(14.dp))
                    GlassSwitch(switch)
                    Spacer(Modifier.width(6.dp))
                } else {
                    if (value.isNotEmpty()) {
                        Spacer(Modifier.width(10.dp))
                        Text(value, style = Txt.Label.copy(fontSize = 15.tsp), color = Ember.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Icon(EmberIcons.ChevronRight, contentDescription = null, tint = Ember.Faint, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

// ---------------- Pop-ups ----------------

@Composable
private fun SettingsSheets(vm: AppViewModel, sheet: SettingsSheet, onDone: () -> Unit) {
    val device = if (LocalIsTv.current) "TV" else "phone"
    when (sheet) {
        SettingsSheet.TEAMS -> TeamPicker(vm, onDone)
        SettingsSheet.OTHER_TVS -> LinkedTvsDialog(vm, onDone)
        SettingsSheet.BANNER -> BannerPickerDialog(vm, onDone)
        SettingsSheet.WEATHER -> WeatherPlaceDialog(vm, onDone)
        SettingsSheet.CLOCK -> ClockThemeDialog(vm, onDone)
        SettingsSheet.AUDIO -> AudioSubtitlesSheet(vm, onDone)
        SettingsSheet.LEAGUES -> LeaguePicker(vm, onDone)
        SettingsSheet.BACKDROP -> BackdropPicker(vm, onDone)
        SettingsSheet.ARRANGE -> ArrangeHomeDialog(vm, onDone)
        SettingsSheet.REMINDERS -> RemindersDialog(vm, onDone)
        SettingsSheet.CHANNELS -> ChannelManager(vm, onDone)
        SettingsSheet.CATEGORIES -> vm.profile?.let { CategoryManager(vm, it, onDone) }
        SettingsSheet.TMDB -> {
            var draft by remember { mutableStateOf(vm.tmdbKey) }
            TextEntryDialog(
                title = "TMDB API key or Read Access Token (themoviedb.org → Settings → API). Leave empty to turn off.",
                value = draft,
                onValueChange = { draft = it.trim() },
                placeholder = "Paste your key",
                onDone = {
                    onDone()
                    if (draft != vm.tmdbKey) vm.saveTmdbKey(draft)
                },
            )
        }
        SettingsSheet.PLAYER -> PlayerPickerDialog(
            vm = vm,
            title = "Video player",
            subtitle = "Which app plays channels, movies and episodes. If something won't play in Streammania, try VLC.",
            includeBuiltIn = true,
            onDismiss = onDone,
        ) { pkg ->
            vm.chooseExternalPlayer(pkg)
            onDone()
        }
        SettingsSheet.SIGN_OUT -> ConfirmSheet(
            "Sign out of Streammania?",
            "Your favourites stay on this $device. You'll need your login details to sign back in.",
            "Sign out",
            onDone,
        ) { vm.signOut() }
        SettingsSheet.UNPAIR -> ConfirmSheet(
            if (vm.pairedPhoneCount == 1) "Unpair your phone?" else "Unpair ${vm.pairedPhoneCount} phones?",
            "To control this TV from a phone again, you'll need to pair it with a new code.",
            "Unpair",
            onDone,
        ) { vm.forgetPairedPhones() }
        SettingsSheet.TEXT_SIZE -> ChoiceSheet(
            "Text size", null,
            TEXT_SIZES.map { (name, size) -> Choice(name, null, name == vm.textSizeLabel) { vm.chooseTextSize(size) } },
            onDone,
        )
        SettingsSheet.SCREENSAVER -> ChoiceSheet(
            "Screensaver", "Starts when the remote is left alone.",
            listOf(3, 5, 10, 0).map { m -> Choice(screensaverLabel(m), null, m == vm.screensaverMinutes) { vm.chooseScreensaver(m) } },
            onDone,
        )
        SettingsSheet.QUALITY -> ChoiceSheet(
            "Quality to play", "For movies, shows and channels that come in more than one.",
            listOf("ask" to null, "best" to "The highest there is", "FHD" to "1080p when there is one", "HD" to "Uses less data").map { (id, about) ->
                Choice(qualityLabel(id), about, id == vm.qualityChoice) { vm.chooseQuality(id) }
            },
            onDone,
        )
        SettingsSheet.START_ON -> ChoiceSheet(
            "When the app opens", null,
            listOf("home" to "Home", "last" to "Last channel", "guide" to "TV guide").map { (id, name) -> Choice(name, null, id == vm.startOn) { vm.chooseStartOn(id) } },
            onDone,
        )
        SettingsSheet.PICTURE -> ChoiceSheet(
            "Picture zoom", "For channels with black bars round the picture.",
            PICTURE_MODES.mapIndexed { i, name -> Choice(name, null, i == vm.pictureMode) { vm.setPicture(i, announce = false) } },
            onDone,
        )
        SettingsSheet.HDR -> ChoiceSheet(
            "4K picture", "For 4K that looks too dark or too bright.",
            listOf(
                Triple("auto", "Automatic", "HLG for channels, HDR10 for movies"),
                Triple("hlg", "HLG", "What most UK sport uses"),
                Triple("hdr10", "HDR10", "What most movies use"),
                Triple("off", "Off", "4K plays as it comes. Try this if it's too bright"),
            ).map { (id, name, about) -> Choice(name, about, id == vm.hdrHint) { vm.chooseHdrHint(id) } },
            onDone,
        )
        SettingsSheet.DIRECTION -> ChoiceSheet(
            "Screen direction", null,
            listOf("Turn with phone", "Upright", "Sideways").mapIndexed { i, name -> Choice(name, null, i == vm.screenDirection) { vm.chooseScreenDirection(i) } },
            onDone,
        )
    }
}

private class Choice(val title: String, val about: String?, val chosen: Boolean, val pick: () -> Unit)

@Composable
private fun ChoiceRow(c: Choice, onClick: () -> Unit) {
    FocusBox(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        focusKey = "choice:${c.title}",
        shape = RoundedCornerShape(16.dp),
        focusedScale = 1f,
        color = Color.Transparent,
        glassEdge = false,
        pressScale = 1f,
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.title, style = Txt.Label.copy(fontSize = 16.tsp, fontWeight = if (c.chosen) FontWeight.SemiBold else FontWeight.Medium), color = Ember.Text)
                if (c.about != null) Text(c.about, style = Txt.Caption, color = Ember.Faint)
            }
            if (c.chosen) {
                Spacer(Modifier.width(12.dp))
                Icon(EmberIcons.Check, contentDescription = "Chosen", tint = Ember.Text, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Every choice for a setting on one glass card, with a tick by the one in use. */
@Composable
private fun ChoiceSheet(title: String, about: String?, choices: List<Choice>, onDone: () -> Unit) {
    val isTv = LocalIsTv.current
    SheetDialog(onDismissRequest = onDone) {
        DialogBackdropBlur()
        Column(
            Modifier
                .padding(if (isTv) 16.dp else 0.dp)
                .width(if (isTv) 460.dp else 440.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle(title, subtitle = about)
            Spacer(Modifier.height(18.dp))
            // Phones: one list with a tick by the choice in use, as in iPhone Settings.
            if (!isTv) LinedColumn(Modifier.fillMaxWidth().weight(1f, fill = false).glassSurface(RoundedCornerShape(19.dp), Color(0x14FFFFFF)).verticalScroll(rememberScrollState())) {
                for (c in choices) ChoiceRow(c) {
                    c.pick()
                    onDone()
                }
            } else Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (c in choices) {
                    SheetOption(
                        c.title,
                        focusKey = "choice:${c.title}",
                        subtitle = c.about,
                        autoFocus = isTv && c.chosen,
                        // Always there, so the names line up; the tick shows only on the one in use.
                        trailing = { dark ->
                            Box(Modifier.size(18.dp)) {
                                if (c.chosen) Icon(EmberIcons.Check, contentDescription = "Chosen", tint = if (dark) Color.Black else Ember.Text, modifier = Modifier.size(18.dp))
                            }
                        },
                    ) {
                        c.pick()
                        onDone()
                    }
                }
            }
        }
    }
}

/** Asks before doing something that's a nuisance to undo. The highlight starts on Cancel. */
@Composable
private fun ConfirmSheet(title: String, about: String, yes: String, onDone: () -> Unit, onYes: () -> Unit) {
    val isTv = LocalIsTv.current
    SheetDialog(onDismissRequest = onDone) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(if (isTv) 520.dp else 440.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(if (isTv) 24.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetTitle(title, subtitle = about)
            Spacer(Modifier.height(24.dp))
            Column(Modifier.width(if (isTv) 340.dp else 400.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetOption("Cancel", focusKey = "confirm:cancel", autoFocus = isTv, onClick = onDone)
                SheetOption(yes, focusKey = "confirm:yes", primary = true) {
                    onDone()
                    onYes()
                }
            }
        }
    }
}
