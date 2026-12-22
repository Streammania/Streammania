package app.embertv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.embertv.data.Match
import app.embertv.data.MatchFinder
import app.embertv.data.MatchHit
import app.embertv.data.MatchState
import app.embertv.data.ScoresClient
import app.embertv.data.TEAM_LEAGUES
import app.embertv.data.TeamScore
import kotlinx.coroutines.delay

// ---------------- Choosing teams ----------------

/** Full-screen picker: a league, then tap clubs to follow or unfollow them. */
@Composable
fun TeamPicker(vm: AppViewModel, onDone: () -> Unit) {
    val isTv = LocalIsTv.current
    var league by remember { mutableStateOf(TEAM_LEAGUES.first()) }
    val load by rememberLoad(league.code) { ScoresClient.teams(league) }

    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogSoftOpen()
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Ember.GlowSoft, Ember.Bg), radius = 1600f)).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Column(Modifier.fillMaxSize().padding(horizontal = if (isTv) 48.dp else 16.dp, vertical = if (isTv) 28.dp else 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!isTv) {
                        IconCircleButton(EmberIcons.Back, "Done", glass = true, onClick = onDone)
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("My teams", style = if (isTv) Txt.Title else Txt.Headline)
                        Text(
                            if (vm.followedTeams.isEmpty()) "Follow clubs for goal alerts and their next match on Home."
                            else "Following " + vm.followedTeams.joinToString(", ") { it.shortName },
                            style = Txt.Caption,
                            color = if (vm.followedTeams.isEmpty()) Ember.Dim else Ember.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isTv) {
                        Spacer(Modifier.width(20.dp))
                        TvButton("Done", icon = "✓", onClick = onDone)
                    }
                }
                Spacer(Modifier.height(14.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(TEAM_LEAGUES, key = { it.code }) { l ->
                        DayChip(l.name, l.code == league.code, "teams:league:${l.code}", autoFocus = isTv && l == TEAM_LEAGUES.first()) { league = l }
                    }
                }
                Spacer(Modifier.height(12.dp))
                when (val r = load) {
                    is LoadResult.Loading -> SkeletonRows(Modifier.weight(1f), underHeader = false)
                    is LoadResult.Err -> ErrorView(r.message, Modifier.weight(1f)) { league = league.copy() }
                    is LoadResult.Ok -> if (r.value.isEmpty()) {
                        EmptyView("Couldn't load the clubs. Check your connection and try again.", Modifier.weight(1f))
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(if (isTv) 4 else 2),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(4.dp, 4.dp, 4.dp, 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(r.value, key = { it.id }) { t ->
                                val on = vm.isFollowing(t)
                                FocusBox(
                                    modifier = Modifier.fillMaxWidth().height(60.dp),
                                    focusKey = "teams:${t.id}",
                                    shape = RoundedCornerShape(12.dp),
                                    focusedScale = 1.04f,
                                    color = if (on) Ember.Text.copy(alpha = 0.18f) else Ember.Card,
                                    focusedColor = Color.White,
                                    onClick = { vm.toggleFollow(t) },
                                ) { focused ->
                                    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                            NetImage(t.logo, Modifier.fillMaxSize(), ContentScale.Fit)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            t.name,
                                            style = Txt.Label,
                                            color = if (focused) Color.Black else Ember.Text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            if (on) EmberIcons.StarFilled else EmberIcons.Star,
                                            contentDescription = if (on) "Following" else "Follow",
                                            tint = if (on) Ember.Text else if (focused) Color(0xFF55555C) else Ember.Faint,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Home card ----------------

/** An upcoming or finished game (your teams', or your leagues'). OK opens "Where's it on?"; holding OK sets a kick-off reminder. */
@Composable
fun MatchCard(match: Match, width: Dp, focusKey: String, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val vm = LocalAppVm.current
    // Which channel it's on, from the guide, for games later today.
    LaunchedEffect(match.id) { vm.lookUpFixtureChannel(match) }
    val channel = vm.fixtureChannels[match.id]?.ifEmpty { null }
    GameCard(
        match = match,
        width = width,
        focusKey = focusKey,
        footer = if (match.state == MatchState.UPCOMING) {
            listOfNotNull(channel, kickoffCountdown(match.kickoff, LocalNow.current)).joinToString(" · ")
        } else null,
        footerIcon = if (match.state == MatchState.UPCOMING && channel != null) EmberIcons.Tv else null,
        reminded = vm.hasMatchReminder(match),
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

/**
 * The one game card, Apple Sports style: the competition and minute on top, both crests either
 * side of a big score, and a line underneath (the channel, or the countdown to kick-off). The team
 * in front stays bright, your own team has a small dot, and live games fill a thin bar as the
 * minutes go by.
 */
@Composable
fun GameCard(
    match: Match,
    width: Dp,
    focusKey: String,
    footer: String?,
    footerIcon: androidx.compose.ui.graphics.vector.ImageVector?,
    reminded: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val vm = LocalAppVm.current
    val live = match.state == MatchState.LIVE
    val followed = remember(vm.followedTeams.size) { vm.followedTeams.map { it.id }.toSet() }
    FocusBox(
        modifier = Modifier.width(width).height(150.dp),
        focusKey = focusKey,
        shape = RoundedCornerShape(18.dp),
        focusedScale = 1.06f,
        color = if (live) Color(0x1FFFFFFF) else Ember.Card,
        focusedColor = Color.White,
        onClick = onClick,
        onLongClick = onLongClick,
    ) { focused ->
        val text = if (focused) Color.Black else Ember.Text
        val dim = if (focused) Color(0xFF55555C) else Ember.Faint
        val hs = match.home.score.toIntOrNull()
        val aws = match.away.score.toIntOrNull()
        val scored = match.state != MatchState.UPCOMING && hs != null && aws != null
        // The team behind is dimmed a little; level, both stay bright.
        fun shade(mine: Int?, theirs: Int?) = if (scored && mine != null && theirs != null && mine < theirs) dim else text
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                // Competition, then the state on the right.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(match.league.name, style = Txt.Caption, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (reminded) {
                        Icon(EmberIcons.Bell, contentDescription = "Reminder set", tint = text, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    when (match.state) {
                        MatchState.LIVE -> {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(Ember.Live))
                            Spacer(Modifier.width(5.dp))
                            Text(match.status, style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = if (focused) Color.Black else Ember.Live)
                        }
                        MatchState.FINISHED -> Text("Full time", style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = dim)
                        MatchState.UPCOMING -> Text(
                            "${formatDay(match.kickoff / 1000)} · ${formatClock(match.kickoff / 1000)}",
                            style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold),
                            color = text,
                        )
                    }
                }
                // The scoreboard: crest and name, the score (or "v"), crest and name.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GameSide(match.home, match.home.id in followed, shade(hs, aws), focused, Modifier.weight(1f))
                    if (scored) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("$hs", style = Txt.Title.copy(fontSize = 28.tsp, fontWeight = FontWeight.Bold), color = shade(hs, aws))
                            Text("–", style = Txt.Title.copy(fontSize = 22.tsp), color = dim, modifier = Modifier.padding(horizontal = 7.dp))
                            Text("$aws", style = Txt.Title.copy(fontSize = 28.tsp, fontWeight = FontWeight.Bold), color = shade(aws, hs))
                        }
                    } else {
                        Text("v", style = Txt.Headline, color = dim, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                    GameSide(match.away, match.away.id in followed, shade(aws, hs), focused, Modifier.weight(1f))
                }
                // The channel, or how long until kick-off.
                Row(Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (footer != null) {
                        if (footerIcon != null) {
                            Icon(footerIcon, contentDescription = null, tint = text, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(footer, style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            // How far through the game: a thin bar along the bottom, like live TV's.
            val progress = if (live) matchProgress(match.status) else null
            if (progress != null) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(if (focused) Color(0x22000000) else Color(0x1FFFFFFF))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(if (focused) Color.Black else Ember.Live))
                }
            }
        }
    }
}

@Composable
private fun GameSide(t: TeamScore, yours: Boolean, color: Color, focused: Boolean, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { NetImage(t.logo, Modifier.fillMaxSize(), ContentScale.Fit) }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (yours) {
                // Your team: a small dot, white on the card, black when it's lit.
                Box(Modifier.size(5.dp).clip(CircleShape).background(if (focused) Color.Black else Color.White))
                Spacer(Modifier.width(5.dp))
            }
            Text(t.shortName, style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** How far through a live game from its minute: "67'" → 0.74, "HT" → 0.5, "45'+2" → 0.5. Null if unknown. */
fun matchProgress(status: String): Float? {
    val s = status.trim().uppercase()
    if (s == "HT" || s.startsWith("HALF")) return 0.5f
    val minute = Regex("^(\\d{1,3})").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    return (minute / 90f).coerceIn(0.02f, 1f)
}

/** "Kicks off in 42 min", "In 5h 20m", "Tomorrow", "In 3 days" for a kick-off at [kickoffMs]. */
fun kickoffCountdown(kickoffMs: Long, nowSec: Long): String {
    val mins = ((kickoffMs / 1000 - nowSec) / 60).coerceAtLeast(0)
    val days = (startOfDay(kickoffMs / 1000) - startOfDay(nowSec)) / 86_400L
    return when {
        mins < 1 -> "Kicking off"
        mins < 60 -> "Kicks off in $mins min"
        mins < 12 * 60 -> "In ${mins / 60}h ${mins % 60}m"
        days <= 0 -> "Later today"
        days == 1L -> "Tomorrow"
        else -> "In $days days"
    }
}

@Composable
private fun CardTeam(t: TeamScore, state: MatchState, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { NetImage(t.logo, Modifier.fillMaxSize(), ContentScale.Fit) }
        Spacer(Modifier.width(10.dp))
        Text(t.shortName, style = Txt.Label, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (state != MatchState.UPCOMING) Text(t.score, style = Txt.Headline.copy(fontSize = 18.tsp), color = color)
    }
}

// ---------------- Goal alerts ----------------

/**
 * A live alert at the top for kick-offs, goals and full time, over whatever's on, in the style of
 * Apple Sports' live scores: the app's icon and a red LIVE with the minute, big crests either side
 * of the score, and a line saying what happened. The side that scored lights up. On the TV it never
 * takes the highlight from what you're doing; on a phone, a tap opens the game.
 */
@Composable
fun BoxScope.TeamAlertBanner(vm: AppViewModel) {
    val alert = vm.teamAlert
    val shown = remember { arrayOfNulls<TeamAlert>(1) }
    if (alert != null) shown[0] = alert
    LaunchedEffect(alert) {
        if (alert != null) {
            delay(9_000)
            vm.dismissTeamAlert(alert)
        }
    }
    val isTv = LocalIsTv.current
    AnimatedVisibility(
        visible = alert != null,
        enter = slideInVertically(androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 380f)) { -it * 2 } + androidx.compose.animation.fadeIn(),
        exit = fadeOut() + androidx.compose.animation.slideOutVertically { -it },
        modifier = Modifier
            .align(if (isTv) Alignment.TopEnd else Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = if (isTv) 28.dp else 10.dp, end = if (isTv) 40.dp else 0.dp),
    ) {
        val a = shown[0] ?: return@AnimatedVisibility
        val m = a.match
        val followed = vm.followedTeams.map { it.id }.toSet()
        val oursHome = m.home.id in followed
        // Which side the goal was for: yours if it was good news, else the other one.
        val scoredHome: Boolean? = if (a.kind != TeamAlert.Kind.GOAL) null else if (a.good != false) oursHome else !oursHome
        val scorer = when (scoredHome) {
            true -> m.home.shortName
            false -> m.away.shortName
            null -> ""
        }
        val ourGoal = a.kind == TeamAlert.Kind.GOAL && a.good != false
        val homeScore = m.home.score.toIntOrNull()
        val awayScore = m.away.score.toIntOrNull()
        val (headline, line) = when (a.kind) {
            TeamAlert.Kind.GOAL -> "GOAL" to (if (ourGoal) "Goal for $scorer!" else "$scorer scored")
            TeamAlert.Kind.KICK_OFF -> "KICK-OFF" to "${m.home.shortName} v ${m.away.shortName} has started"
            TeamAlert.Kind.FULL_TIME -> "FULL TIME" to when {
                homeScore == null || awayScore == null -> "${m.home.shortName} v ${m.away.shortName}"
                homeScore == awayScore -> "It finished level"
                (homeScore > awayScore) -> "${m.home.shortName} win"
                else -> "${m.away.shortName} win"
            }
        }
        Column(
            Modifier
                .width(if (isTv) 420.dp else 360.dp)
                .liquidGlass(RoundedCornerShape(26.dp))
                .then(if (ourGoal) Modifier.border(1.5.dp, Color(0xB3FFFFFF), RoundedCornerShape(26.dp)) else Modifier)
                .then(
                    if (isTv) Modifier
                    else Modifier.clickable {
                        vm.dismissTeamAlert(a)
                        vm.watchKickoff(m)
                    }
                )
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            // Who's telling you, and how far in: like a notification's header.
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(app.embertv.R.drawable.brand_mark),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)),
                )
                Spacer(Modifier.width(7.dp))
                Text("STREAMMANIA", style = Txt.Caption.copy(fontSize = 11.tsp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp), color = Ember.Dim)
                Spacer(Modifier.weight(1f))
                if (m.state == MatchState.LIVE) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Ember.Live))
                    Spacer(Modifier.width(6.dp))
                    Text("LIVE  ${m.status}", style = Txt.Caption.copy(fontWeight = FontWeight.Bold), color = Ember.Live)
                } else {
                    Text(m.status.ifBlank { "FT" }, style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = Ember.Dim)
                }
            }
            Spacer(Modifier.height(12.dp))
            // The scoreboard: crests either side, the side that scored lit up.
            Row(verticalAlignment = Alignment.CenterVertically) {
                AlertSide(m.home.logo, m.home.shortName, Modifier.weight(1f))
                ScoreDigit(m.home.score, lit = scoredHome == true)
                Text("–", style = Txt.Title.copy(fontSize = 26.tsp, fontWeight = FontWeight.Bold), color = Ember.Dim, modifier = Modifier.padding(horizontal = 10.dp))
                ScoreDigit(m.away.score, lit = scoredHome == false)
                AlertSide(m.away.logo, m.away.shortName, Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            // What happened.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (ourGoal) Color.White else Color(0x24FFFFFF))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(headline, style = Txt.Caption.copy(fontSize = 11.tsp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp), color = if (ourGoal) Color.Black else Ember.Text)
                }
                Spacer(Modifier.width(9.dp))
                Text(line, style = Txt.Label.copy(fontWeight = FontWeight.SemiBold), color = Ember.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(m.league.name, style = Txt.Caption, color = Ember.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).widthIn(max = 130.dp))
            }
            if (!isTv && m.state == MatchState.LIVE) {
                Text("Tap to watch", style = Txt.Caption, color = Ember.Faint, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** One side of the alert's scoreboard: the crest in a glass circle, the short name under it. */
@Composable
private fun AlertSide(logo: String, name: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp).glassSurface(CircleShape, Color(0x1AFFFFFF)), contentAlignment = Alignment.Center) {
            if (logo.isNotBlank()) NetImage(logo, Modifier.fillMaxSize().padding(8.dp), ContentScale.Fit)
            else Text(name.take(3).uppercase(), style = Txt.Caption.copy(fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(6.dp))
        Text(name, style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = Ember.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A score, big; the side that just scored glows white and grows for a moment. */
@Composable
private fun ScoreDigit(score: String, lit: Boolean) {
    val grow = remember { androidx.compose.animation.core.Animatable(if (lit) 1.35f else 1f) }
    LaunchedEffect(lit, score) {
        if (lit) {
            grow.snapTo(1.35f)
            grow.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 220f))
        }
    }
    Text(
        score.ifBlank { "0" },
        style = Txt.Title.copy(fontSize = 34.tsp, fontWeight = FontWeight.Bold),
        color = if (lit) Color.White else Ember.Text.copy(alpha = 0.85f),
        modifier = Modifier.graphicsLayer {
            scaleX = grow.value
            scaleY = grow.value
        },
    )
}

// ---------------- Where's it on? ----------------

/** Searches your channels for [match] and lists where it's showing. */
@Composable
fun MatchFinderDialog(vm: AppViewModel, match: Match) {
    val repo = vm.repo ?: return
    val isTv = LocalIsTv.current
    val now = LocalNow.current
    // Start with what Live Sport Now already found, then refresh.
    var hits by remember(match.id) {
        mutableStateOf(vm.liveSport.firstOrNull { it.match.id == match.id }?.hits.orEmpty())
    }
    var checked by remember(match.id) { mutableIntStateOf(0) }
    var total by remember(match.id) { mutableIntStateOf(0) }
    var done by remember(match.id) { mutableStateOf(false) }
    // How many channel guides to read; "Search more channels" reads many more.
    var budget by remember(match.id) { mutableIntStateOf(60) }
    LaunchedEffect(match.id, budget) {
        done = false
        hits = MatchFinder.find(repo, match, now, guideBudget = budget) { c, t, h ->
            checked = c
            total = t
            hits = h
        }
        done = true
    }
    val close = { vm.findingMatch = null }
    val status = when (match.state) {
        MatchState.LIVE -> "Live now · ${match.home.score}–${match.away.score} · ${match.status} · ${match.league.name}"
        MatchState.UPCOMING -> "${formatDay(match.kickoff / 1000, now)} ${formatClock(match.kickoff / 1000)} · ${match.league.name}"
        MatchState.FINISHED -> "Finished ${match.home.score}–${match.away.score} · ${match.league.name}"
    }

    Dialog(onDismissRequest = close) {
        DialogBackdropBlur()
        Column(
            Modifier
                .width(if (isTv) 600.dp else 500.dp)
                .heightIn(max = if (isTv) 520.dp else 660.dp)
                .liquidGlass(RoundedCornerShape(28.dp))
                .padding(if (isTv) 24.dp else 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (isTv) {
                Text("WHERE'S IT ON?", style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp), color = Ember.Dim)
            } else {
                // Phones: an Apple sheet header, the title with a round close button.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(32.dp))
                    Text(
                        "Where's it on?",
                        style = Txt.Label.copy(fontSize = 17.tsp, fontWeight = FontWeight.Bold),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    IconCircleButton(EmberIcons.Close, "Close", size = 32.dp, background = Color(0x1FFFFFFF), glass = true, onClick = close)
                }
            }
            Spacer(Modifier.height(if (isTv) 10.dp else 14.dp))
            MatchHeader(match, now)
            // Where to watch it, or (once it's kicked off) the goals, cards and stats instead.
            var tab by remember(match.id) { mutableIntStateOf(0) }
            if (match.state != MatchState.UPCOMING) {
                Spacer(Modifier.height(14.dp))
                SegmentedTabs(listOf("Where to watch", "Stats"), tab) { tab = it }
            }
            Spacer(Modifier.height(16.dp))
            if (tab == 1) {
                MatchStatsView(match, Modifier.weight(1f, fill = false))
            } else {
            // Channels whose name or guide names both teams. Only if there are none, the weaker guesses.
            val certain = hits.filter { it.score >= 8 }
            val shown = (certain.ifEmpty { hits }).take(40)
            val guessing = certain.isEmpty() && shown.isNotEmpty()
            LazyColumn(
                Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = if (isTv) 16.dp else 0.dp, vertical = 4.dp),
            ) {
                if (shown.isNotEmpty()) {
                    item(key = "section") {
                        Column {
                            SheetSection(if (guessing) "Might be showing it" else "Showing it")
                            if (guessing && done) {
                                Text(
                                    "These mention one of the teams. Check before settling in.",
                                    style = Txt.Caption,
                                    color = Ember.Faint,
                                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                                )
                            }
                        }
                    }
                }
                if (!isTv && shown.isNotEmpty()) {
                    // Phones: one Apple grouped list, rows split by hairlines.
                    item(key = "group") {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0x14FFFFFF))) {
                            shown.forEachIndexed { i, h ->
                                if (i > 0) Box(Modifier.padding(start = 78.dp).fillMaxWidth().height(0.5.dp).background(Color(0x22FFFFFF)))
                                FoundRow(h, best = i == 0 && h.score >= 8, now = now) { vm.playFound(shown, i) }
                            }
                        }
                    }
                }
                if (isTv) itemsIndexed(shown, key = { _, h -> h.channel.streamId }) { i, h ->
                    val p = h.programme
                    SheetOption(
                        title = h.channel.name,
                        subtitle = p?.let { if (it.isLive(now)) "Now: ${it.title}" else "${formatClock(it.start)}  ${it.title}" },
                        focusKey = "find:${h.channel.streamId}",
                        autoFocus = isTv && i == 0,
                        leading = { ChannelLogo(h.channel.icon, h.channel.name, Modifier.size(width = 54.dp, height = 36.dp)) },
                        trailing = if (i == 0 && h.score >= 8) { dark ->
                            Box(
                                Modifier.clip(RoundedCornerShape(7.dp))
                                    .background(if (dark) Color(0x14000000) else Color(0x24FFFFFF))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text("Best match", style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = if (dark) Color.Black else Ember.Text)
                            }
                        } else null,
                    ) { vm.playFound(shown, i) }
                }
                if (!done) {
                    item(key = "searching") {
                        Column {
                            Text(
                                if (total == 0) "Searching your channels…" else "Checking the guide on $checked of $total sports channels…",
                                style = Txt.Caption,
                                color = Ember.Faint,
                                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                            )
                            if (shown.isEmpty()) SkeletonRows(Modifier.height(180.dp), rows = 3, underHeader = false)
                        }
                    }
                }
                if (done && hits.none { it.score >= 8 } && budget < 200) {
                    item(key = "more") {
                        Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                            GlassButton("Search more channels", EmberIcons.Search) { budget = 200 }
                        }
                    }
                }
                if (done && hits.isEmpty()) {
                    item(key = "none") {
                        Text(
                            "Not found in your channels or guide yet. Event channels are often added on the day, so try again nearer kick-off.",
                            style = Txt.Body,
                            color = Ember.Dim,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        )
                    }
                }
            }
            }
            Spacer(Modifier.height(14.dp))
            // The two actions as frosted buttons, apart from the channels.
            val pinned = vm.pinnedMatch?.id == match.id
            if (isTv) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassButton(if (pinned) "Unpin score" else "Pin score", EmberIcons.Football, autoFocus = done && hits.isEmpty()) {
                        if (pinned) vm.unpinMatch() else vm.pinMatch(match)
                        close()
                    }
                    GlassButton("Close", EmberIcons.Close, onClick = close)
                }
            } else {
                PillButton(if (pinned) "Unpin score" else "Pin score to the corner", Modifier.fillMaxWidth(), icon = EmberIcons.Football) {
                    if (pinned) vm.unpinMatch() else vm.pinMatch(match)
                    close()
                }
            }
        }
    }
}

/** Apple's segmented control: a frosted track with the chosen option in white. */
@Composable
private fun SegmentedTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val isTv = LocalIsTv.current
    Row(
        Modifier.glassSurface(RoundedCornerShape(20.dp), Color(0x14FFFFFF)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { i, label ->
            val chosen = i == selected
            FocusBox(
                modifier = Modifier.height(if (isTv) 38.dp else 34.dp),
                focusKey = "matchtab:$i",
                shape = RoundedCornerShape(17.dp),
                focusedScale = 1.04f,
                color = if (chosen) Color(0x33FFFFFF) else Color.Transparent,
                focusedColor = Color.White,
                glassEdge = false,
                onClick = { onSelect(i) },
            ) { focused ->
                Box(Modifier.fillMaxHeight().padding(horizontal = if (isTv) 22.dp else 18.dp), contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        style = Txt.Label.copy(fontSize = 14.tsp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (focused) Color.Black else if (chosen) Ember.Text else Ember.Dim,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Goals and cards down the middle (home on the left, away on the right), then the team stats with bars. */
@Composable
private fun MatchStatsView(match: Match, modifier: Modifier) {
    val isTv = LocalIsTv.current
    var detail by remember(match.id) { mutableStateOf<app.embertv.data.MatchDetail?>(null) }
    var loaded by remember(match.id) { mutableStateOf(false) }
    LaunchedEffect(match.id) {
        while (true) {
            ScoresClient.detail(match)?.let { detail = it }
            loaded = true
            if (match.state != MatchState.LIVE) break
            delay(60_000)
        }
    }
    val d = detail
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = if (isTv) 16.dp else 0.dp, vertical = 4.dp)) {
        when {
            !loaded -> item(key = "loading") { SkeletonLines(Modifier.fillMaxWidth().padding(8.dp), widths = listOf(0.9f, 0.7f, 0.8f, 0.6f)) }
            d == null || (d.events.isEmpty() && d.stats.isEmpty()) -> item(key = "none") {
                Text(
                    "No stats for this game yet. They usually appear a few minutes after kick-off.",
                    style = Txt.Body,
                    color = Ember.Dim,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
            }
            else -> {
                if (d.events.isNotEmpty()) {
                    item(key = "ev-h") { SheetSection("Goals & cards") }
                    item(key = "ev") {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x12FFFFFF)).padding(vertical = 6.dp)) {
                            d.events.forEachIndexed { i, e -> StatsItem("ev:$i") { dark -> EventRow(e, dark) } }
                        }
                    }
                }
                if (d.stats.isNotEmpty()) {
                    item(key = "st-h") { SheetSection("Stats", Modifier.padding(top = 16.dp)) }
                    item(key = "st") {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x12FFFFFF)).padding(vertical = 6.dp),
                        ) {
                            d.stats.forEachIndexed { i, st -> StatsItem("st:$i") { dark -> StatRow(st, dark) } }
                        }
                    }
                }
            }
        }
    }
}

/**
 * One row of the stats. TVs: it takes focus like every list in the app (white, with black text), so the
 * remote can move down through it. Phones: just the row.
 */
@Composable
private fun StatsItem(key: String, content: @Composable (dark: Boolean) -> Unit) {
    if (!LocalIsTv.current) {
        content(false)
        return
    }
    FocusBox(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        focusKey = "matchstats:$key",
        shape = RoundedCornerShape(12.dp),
        focusedScale = 1.02f,
        color = Color.Transparent,
        focusedColor = Color.White,
        glassEdge = false,
        onClick = {},
    ) { focused -> content(focused) }
}

@Composable
private fun EventRow(e: app.embertv.data.MatchEvent, dark: Boolean) {
    val text = if (dark) Color.Black else Ember.Text
    val dim = if (dark) Color(0xFF55555C) else Ember.Dim
    val label = e.player.ifBlank { if (e.kind == app.embertv.data.MatchEventKind.YELLOW || e.kind == app.embertv.data.MatchEventKind.RED) "Card" else "Goal" } +
        when (e.kind) {
            app.embertv.data.MatchEventKind.PENALTY -> " (pen)"
            app.embertv.data.MatchEventKind.OWN_GOAL -> " (og)"
            else -> ""
        }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (e.home) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = Txt.Label.copy(fontSize = 14.tsp, fontWeight = FontWeight.SemiBold), color = text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                EventIcon(e.kind, dark)
            }
        }
        Text(
            e.minute.ifBlank { "–" },
            style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold),
            color = dim,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(64.dp),
            maxLines = 1,
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (!e.home) Row(verticalAlignment = Alignment.CenterVertically) {
                EventIcon(e.kind, dark)
                Spacer(Modifier.width(8.dp))
                Text(label, style = Txt.Label.copy(fontSize = 14.tsp, fontWeight = FontWeight.SemiBold), color = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun EventIcon(kind: app.embertv.data.MatchEventKind, dark: Boolean) {
    when (kind) {
        app.embertv.data.MatchEventKind.YELLOW, app.embertv.data.MatchEventKind.RED -> Box(
            Modifier
                .size(width = 11.dp, height = 15.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (kind == app.embertv.data.MatchEventKind.RED) Ember.Live else Color(0xFFFFD60A))
        )
        else -> Icon(EmberIcons.Football, contentDescription = "Goal", tint = if (dark) Color.Black else Ember.Text, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun StatRow(st: app.embertv.data.MatchStat, dark: Boolean) {
    val text = if (dark) Color.Black else Ember.Text
    val dim = if (dark) Color(0xFF55555C) else Ember.Dim
    val strong = if (dark) Color.Black else Color.White
    val weak = if (dark) Color(0x33000000) else Color(0x59FFFFFF)
    val h = st.home.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 0f
    val a = st.away.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 0f
    val total = h + a
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.home, style = Txt.Label.copy(fontWeight = if (h > a) FontWeight.Bold else FontWeight.Medium), color = text, modifier = Modifier.width(56.dp))
            Text(st.label, style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = dim, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Text(st.away, style = Txt.Label.copy(fontWeight = if (a > h) FontWeight.Bold else FontWeight.Medium), color = text, textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
        }
        Spacer(Modifier.height(6.dp))
        // Who's ahead: the home share in white from the left, the away share fainter from the right.
        Row(Modifier.fillMaxWidth().height(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val hf = if (total > 0f) (h / total).coerceIn(0.02f, 0.98f) else 0.5f
            Box(Modifier.weight(hf).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(if (h >= a) strong else weak))
            Box(Modifier.weight(1f - hf).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(if (a > h) strong else weak))
        }
    }
}

/** Phones: one channel showing the match, Apple list style: logo, clean name and quality, what's on, and a play button. */
@Composable
private fun FoundRow(h: app.embertv.data.MatchHit, best: Boolean, now: Long, onClick: () -> Unit) {
    val (name, tag) = channelParts(h.channel.name)
    val p = h.programme
    Row(
        Modifier.fillMaxWidth().pressable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(h.channel.icon, h.channel.name, Modifier.size(width = 54.dp, height = 36.dp).clip(RoundedCornerShape(8.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (best) Text("BEST MATCH", style = Txt.Caption.copy(fontSize = 11.tsp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp), color = Ember.Dim)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = Txt.Label.copy(fontWeight = FontWeight.SemiBold), color = Ember.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (tag != null) {
                    Spacer(Modifier.width(6.dp))
                    ChannelQualityTag(tag)
                }
            }
            if (p != null) {
                Text(
                    if (p.isLive(now)) p.title else "${formatClock(p.start)} · ${p.title}",
                    style = Txt.Caption,
                    color = Ember.Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(if (best) Color.White else Color(0x24FFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(EmberIcons.Play, contentDescription = "Watch", tint = if (best) Color.Black else Color.White, modifier = Modifier.size(14.dp))
        }
    }
}

/**
 * A little scoreboard: each team's badge and name either side of the score (or "v"), with a pill
 * underneath for how it stands: LIVE and the minute, a countdown, or full time.
 */
@Composable
private fun MatchHeader(match: Match, now: Long) {
    val started = match.state != MatchState.UPCOMING
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        HeaderTeam(match.home, Modifier.weight(1f))
        Text(
            if (started) "${match.home.score} – ${match.away.score}" else "v",
            style = if (started) Txt.LargeTitle else Txt.Title.copy(color = Ember.Dim),
            color = if (started) Ember.Text else Ember.Dim,
            modifier = Modifier.padding(horizontal = 18.dp),
        )
        HeaderTeam(match.away, Modifier.weight(1f))
    }
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        when (match.state) {
            MatchState.LIVE -> {
                Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Ember.Live).padding(horizontal = 7.dp, vertical = 2.dp)) {
                    Text("LIVE", style = Txt.Caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp), color = Color.White)
                }
                Spacer(Modifier.width(8.dp))
                Text(match.status, style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = Ember.Text)
            }
            MatchState.UPCOMING -> Box(Modifier.glassSurface(RoundedCornerShape(10.dp), Color(0x1FFFFFFF)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text(
                    "${kickoffCountdown(match.kickoff, now)} · ${formatDay(match.kickoff / 1000, now)} ${formatClock(match.kickoff / 1000)}",
                    style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold),
                    color = Ember.Text,
                )
            }
            MatchState.FINISHED -> Box(Modifier.glassSurface(RoundedCornerShape(10.dp), Color(0x1FFFFFFF)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text("Full time", style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold), color = Ember.Text)
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(match.league.name, style = Txt.Caption, color = Ember.Dim, maxLines = 1)
    }
}

@Composable
private fun HeaderTeam(t: TeamScore, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { NetImage(t.logo, Modifier.fillMaxSize(), ContentScale.Fit) }
        Spacer(Modifier.height(6.dp))
        Text(t.shortName, style = Txt.Label.copy(fontWeight = FontWeight.SemiBold), color = Ember.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------- Live Sport Now ----------------

/** A match on now, with where it's showing. OK plays it; holding OK pins its score to the corner. */
@Composable
fun SportCard(item: AppViewModel.LiveSport, width: Dp, focusKey: String, onClick: () -> Unit, onLongClick: () -> Unit) {
    val m = item.match
    val channel = item.hits.firstOrNull()?.channel
    val others = item.hits.size - 1
    GameCard(
        match = m,
        width = width,
        focusKey = focusKey,
        footer = when {
            channel == null && item.searching -> "Finding channels…"
            channel == null -> "Find the channel"
            others > 0 -> "${channelParts(channel.name).first} + $others more"
            else -> channelParts(channel.name).first
        },
        footerIcon = if (channel != null) EmberIcons.Play else EmberIcons.Search,
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

// ---------------- Score bug ----------------

/** A pinned match's score in the top corner, over whatever's on. It glows when the score changes. */
@Composable
fun BoxScope.ScoreBug(vm: AppViewModel) {
    val m = vm.pinnedMatch ?: return
    val isTv = LocalIsTv.current
    var flashing by remember { mutableStateOf(false) }
    val changedAt = vm.pinnedChangedAt
    LaunchedEffect(changedAt) {
        if (changedAt > 0 && System.currentTimeMillis() - changedAt < 10_000) {
            flashing = true
            delay(8_000)
            flashing = false
        }
    }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            // Over a video it sits top left like a broadcaster's score; in the menus it moves to the
            // bottom right on TVs so it never covers the logo and tabs.
            .then(
                if (isTv && !vm.playerOpen) {
                    Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = 26.dp)
                } else {
                    Modifier
                        .align(Alignment.TopStart)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(start = if (isTv) 40.dp else 12.dp, top = if (isTv) 26.dp else 8.dp)
                }
            )
            // Frosted like everything else; when the score changes it lights up white for a few seconds.
            .glassSurface(shape, if (flashing) Color(0x40FFFFFF) else Color(0xCC121216))
            .border(if (flashing) 1.5.dp else 0.dp, if (flashing) Color.White else Color.Transparent, shape)
            .then(if (!isTv) Modifier.pressable { vm.unpinMatch() } else Modifier)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(20.dp)) { NetImage(m.home.logo, Modifier.fillMaxSize(), ContentScale.Fit) }
        Spacer(Modifier.width(7.dp))
        Text(m.home.shortName.take(3).uppercase(), style = Txt.Label.copy(fontWeight = FontWeight.SemiBold))
        Spacer(Modifier.width(10.dp))
        Text(
            if (m.state == MatchState.UPCOMING) "v" else "${m.home.score}–${m.away.score}",
            style = Txt.Headline.copy(fontSize = 18.tsp, fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.width(10.dp))
        Text(m.away.shortName.take(3).uppercase(), style = Txt.Label.copy(fontWeight = FontWeight.SemiBold))
        Spacer(Modifier.width(7.dp))
        Box(Modifier.size(20.dp)) { NetImage(m.away.logo, Modifier.fillMaxSize(), ContentScale.Fit) }
        // A hairline divider, then the minute with a red live dot (or FT / kick-off time).
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width(1.dp).height(16.dp).background(Color(0x33FFFFFF)))
        Spacer(Modifier.width(10.dp))
        if (m.state == MatchState.LIVE) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(Ember.Live))
            Spacer(Modifier.width(5.dp))
        }
        Text(
            when (m.state) {
                MatchState.LIVE -> m.status
                MatchState.FINISHED -> "FT"
                MatchState.UPCOMING -> formatClock(m.kickoff / 1000)
            },
            style = Txt.Caption.copy(fontWeight = FontWeight.SemiBold),
            color = if (m.state == MatchState.LIVE) Ember.Text else Ember.Dim,
        )
    }
}
