package app.tramio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import app.tramio.core.ride.Amount
import app.tramio.core.story.Topic
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.live.Zbiorkom
import app.tramio.core.network.Mode
import app.tramio.core.network.Service
import app.tramio.core.network.Pattern
import app.tramio.core.story.Language
import app.tramio.core.story.Photo
import app.tramio.model.AppModel
import app.tramio.model.HOME
import app.tramio.model.Stage
import kotlin.math.roundToInt

/** Every line of the city, for riders who know better than the app, or who are at home. [first] is open already. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Lines(model: AppModel, top: Dp, bottom: Dp, first: Pair<String, Service>?, onClose: () -> Unit) {
    var line by remember { mutableStateOf(first) }
    // In a ride somebody looks up where one line goes. The choice among all of them is for whoever is about to board.
    val riding = model.stage == Stage.RIDING
    BackHandler(line != null && !riding) { line = null }
    val chosen = line
    if (chosen != null) Directions(model, chosen.first, chosen.second, top, bottom, { line = null }.takeUnless { riding }, onClose)
    else {
        var query by remember { mutableStateOf("") }
        val all = remember(model.network) { model.network.patterns.map { it.line to it.service }.distinct() }
        val told = remember(model.network, model.library, model.taste.topics) { model.linesWithStories() }
        val shown = remember(query, all) { all.filter { (line) -> line.trimStart { !it.isDigit() }.startsWith(query.trim()) || line.startsWith(query.trim(), ignoreCase = true) } }
        Tramio.look.Page(Tramio.text.chooseLine, top, null, onClose) {
            Box(Modifier.padding(horizontal = Edge)) { Tramio.look.SearchField(Tramio.text.searchLine, query) { query = it } }
            Text(Tramio.text.storyLines, Tramio.type.label, Tramio.colors.soft, Modifier.padding(start = Edge + 2.dp, top = 12.dp))
            LazyVerticalGrid(GridCells.Adaptive(72.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge, end = Edge, top = 14.dp, bottom = bottom + 30.dp), verticalArrangement = Arrangement.spacedBy(9.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                for (service in Service.entries) {
                    val some = shown.filter { it.second == service }
                    items(some, key = { "$service${it.first}" }) { (name, m) ->
                        Tramio.look.LineTile(name, m, name in told) { line = name to m }
                    }
                    if (some.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(6.dp)) }
                }
                if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text(Tramio.text.noSuchLine, color = Tramio.colors.soft) }
            }
        }
    }
}

@Composable
private fun Directions(model: AppModel, line: String, service: Service, top: Dp, bottom: Dp, back: (() -> Unit)?, onClose: () -> Unit) {
    // One entry per destination: the run that is made most often.
    val ways = remember(line, model.network) {
        model.network.line(line).groupBy { it.headsign }.values
            .map { same -> same.maxBy { p -> p.starts.values.maxOfOrNull { it.size } ?: 0 } }
            .sortedByDescending { p -> p.starts.values.maxOfOrNull { it.size } ?: 0 }
            // Runs to the depot are for the vehicle, not for a rider choosing a direction.
            .let { all -> all.filterNot { it.headsign.startsWith("Zjazd") }.ifEmpty { all } }.take(6)
    }
    val title = when (service.mode) { Mode.TRAM -> Tramio.text.tram(line); Mode.BUS -> Tramio.text.bus(line) }
    Tramio.look.Page(title, top, back, onClose) { LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge, end = Edge, top = 4.dp, bottom = bottom + 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(ways, key = { it.id }) { Way(model, it, onClose) }
    } }
}

@Composable
private fun Way(model: AppModel, p: Pattern, onClose: () -> Unit) {
    val t = Tramio.text
    val c = Tramio.colors
    val stories = remember(p, model.language) { model.stories(p) }
    Tramio.look.Card(Place(0, 1)) {
        Text(t.towards, Tramio.type.label, c.soft)
        Text(p.headsign, Tramio.type.heading, lines = 1)
        Text("${p.stops.first().name}  ·  ${t.minutes((p.seconds / 60).roundToInt())}  ·  ${if (stories.isNotEmpty()) t.stories(stories.size) else if (model.hiddenByTaste(p)) t.noneOfYoursShort else t.noStories.lowercase()}", Tramio.type.label, c.soft, Modifier.padding(top = 3.dp), lines = 2)
        if (stories.isNotEmpty()) FlowRow(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp), maxLines = 1) {
            stories.filter { it.story.photo != null }.take(5).forEach { Thumb(it.story, c.of(p.service).ink, 50.dp) }
        }
        // Nobody leaves the ride by looking at another line.
        if (model.stage != Stage.RIDING) Tramio.look.Choices(
            t.ride, { model.begin(p); onClose() },
            t.rehearse.takeIf { stories.isNotEmpty() }, {
                // Straight to the first story: nobody at home waits for a bus.
                val from = p.alongAt((stories.first().start - 6).coerceAtLeast(0.0))
                model.rehearse(p, from)
                onClose()
            },
            p.service, Modifier.padding(top = 16.dp),
        )
    }
}

private enum class Inside { STORIES, SOURCES, LICENCES }

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Settings(model: AppModel, top: Dp, bottom: Dp, onClose: () -> Unit) {
    var inside by remember { mutableStateOf<Inside?>(null) }
    val back = { inside = if (inside == Inside.LICENCES) Inside.SOURCES else null }
    BackHandler(inside != null, back)
    when (inside) {
        Inside.STORIES -> Stories(model, top, bottom, back, onClose)
        Inside.SOURCES -> Sources(model, top, bottom, back, { inside = Inside.LICENCES }, onClose)
        Inside.LICENCES -> Licences(model, top, bottom, back, onClose)
        null -> Menu(model, top, bottom, { inside = it }, onClose)
    }
}

@Composable
private fun Cards(bottom: Dp, content: LazyListScope.() -> Unit) = LazyColumn(
    Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge, end = Edge, top = 4.dp, bottom = bottom + 30.dp), verticalArrangement = Arrangement.spacedBy(Tramio.look.cardGap), content = content,
)

@Composable
private fun Menu(model: AppModel, top: Dp, bottom: Dp, open: (Inside) -> Unit, onClose: () -> Unit) {
    val t = Tramio.text
    var known by remember { mutableStateOf(model.heardCount) }
    Tramio.look.Page(t.settings, top, null, onClose) {
        Cards(bottom) {
            item {
                val some = model.taste.topics.size
                val detail = listOfNotNull(
                    if (some < Topic.entries.size) t.someTopics(some, Topic.entries.size) else null,
                    if (model.taste.amount != Amount.ALL) t.amount(model.taste.amount).let { if (some < Topic.entries.size) it.lowercase() else it } else null,
                ).joinToString("  ·  ").ifEmpty { t.everything }
                Tramio.look.Door(t.whatToTell, detail, Place(0, 7)) { open(Inside.STORIES) }
            }
            item {
                Tramio.look.Card(Place(1, 7)) {
                    // With large letters the switch does not fit beside its name and goes below it.
                    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(t.language, Tramio.type.strong)
                        Tramio.look.Switch(listOf(Language.PL to "Polski", Language.EN to "English"), model.language) { model.choose(it) }
                    }
                }
            }
            item {
                val hers = model.library.stories.count { s -> s.readings.any { it.language == model.language } }
                Tramio.look.Card(Place(2, 7)) {
                    if (hers > 0) FlowRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(t.voice, Tramio.type.strong)
                        Tramio.look.Switch(listOf(false to t.man, true to t.woman), model.woman) { model.choose(it) }
                    }
                    Text(listOfNotNull(t.herStories(hers, model.library.stories.size).takeIf { hers > 0 && model.woman }, t.voiceNote(model.library.voice)).joinToString(" "), Tramio.type.label, Tramio.colors.soft)
                }
            }
            if (model.store.downloads) item { Tramio.look.Card(Place(3, 7)) { OnPhone(model) } }
            item {
                Tramio.look.Card(Place(4, 7)) {
                    Text(t.heard(known), Tramio.type.body)
                    if (known > 0) Text(t.forget, Tramio.type.strong, Tramio.colors.me, Modifier.press { model.forgetHeard(); known = 0 }.padding(top = 10.dp))
                }
            }
            item { Tramio.look.Door(t.somethingOff, t.somethingOffNote, Place(5, 7)) { model.report() } }
            item { Tramio.look.Door(t.sources, null, Place(6, 7)) { open(Inside.SOURCES) } }
        }
    }
}

/** How much of the city has been downloaded, and whether the rest should be. */
@Composable
private fun ColumnScope.OnPhone(model: AppModel) {
    val t = Tramio.text
    val store = model.store
    val (here, whole) = store.share(model.language).let { (a, b) -> a / 1_000_000 to b / 1_000_000 }
    val done = here == whole
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Text(t.onPhone, Tramio.type.strong)
        Text(t.share(here, whole), Tramio.type.body, Tramio.colors.soft)
    }
    Text(if (done) t.allHere else if (store.auto) t.overWifiNote else t.asNeededNote, Tramio.type.label, Tramio.colors.soft, Modifier.padding(top = 4.dp, bottom = 10.dp))
    Tramio.look.Switch(listOf(true to t.overWifi, false to t.asNeeded), store.auto) { model.fill(it) }
    val action = Modifier.padding(top = 12.dp)
    if (store.filling) Text(t.fetchingAll, Tramio.type.strong, Tramio.colors.soft, action)
    else if (!done) Text(t.fetchNow, Tramio.type.strong, Tramio.colors.me, Modifier.press { model.fillNow() }.then(action))
    // Also in the middle of a download, which it ends.
    if (store.spare) Text(t.removeDownloads, Tramio.type.strong, Tramio.colors.me, Modifier.press { model.clearCity() }.then(action))
}

/** What to tell about, and how much of it. */
@Composable
private fun Stories(model: AppModel, top: Dp, bottom: Dp, back: () -> Unit, onClose: () -> Unit) {
    val t = Tramio.text
    val taste = model.taste
    Tramio.look.Page(t.whatToTell, top, back, onClose) {
        Cards(bottom) {
            item {
                Tramio.look.Card(Place(0, 2)) {
                    Text(t.howMuch, Tramio.type.label, Tramio.colors.soft)
                    Text(t.amount(taste.amount), Tramio.type.heading, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
                    Tramio.look.Steps(t.howMuch, taste.amount.ordinal, Amount.entries.lastIndex, t.amount(taste.amount)) { model.choose(taste.copy(amount = Amount.entries[it])) }
                    Text(t.silenceAfter(taste.amount), Tramio.type.label, Tramio.colors.soft, Modifier.padding(top = 6.dp))
                }
            }
            item {
                Tramio.look.Card(Place(1, 2)) {
                    Text(t.topics, Tramio.type.label, Tramio.colors.soft, Modifier.padding(bottom = 10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (topic in Topic.entries) Tramio.look.Toggle(Tramio.icons.topics.getValue(topic), t.topic(topic), model.storiesAbout(topic), topic in taste.topics) { on ->
                            // With no topic at all there would be nothing left to tell.
                            val topics = if (on) taste.topics + topic else taste.topics - topic
                            if (topics.isNotEmpty()) model.choose(taste.copy(topics = topics))
                        }
                    }
                    Text(t.mixed, Tramio.type.label, Tramio.colors.soft, Modifier.padding(top = 14.dp))
                }
            }
        }
    }
}

@Composable
private fun Sources(model: AppModel, top: Dp, bottom: Dp, back: () -> Unit, licences: () -> Unit, onClose: () -> Unit) {
    val photos = remember(model.library) { model.library.stories.flatMap { listOfNotNull(it.photo, it.then) }.distinctBy { it.source }.sortedBy { it.author } }
    Tramio.look.Page(Tramio.text.sources, top, back, onClose) {
        Cards(bottom) {
            item {
                Tramio.look.Card(Place(0, 2)) {
                    Source(Tramio.text.dataFrom, Zbiorkom.HOME, model)
                    Source("© OpenStreetMap (ODbL), Protomaps", "https://www.openstreetmap.org/copyright", model)
                    Source("Zarząd Transportu Miejskiego w Warszawie, ${model.network.version.take(10)}", "https://www.wtp.waw.pl", model)
                    Source("GTFS: Mikołaj Kuranowski", "https://mkuran.pl/gtfs/", model)
                    Source("Tramio ${model.phone.version}, AGPL-3.0", HOME, model)
                }
            }
            item { Tramio.look.Door(Tramio.text.licences, Tramio.text.licencesOf, Place(1, 2), licences) }
            items(photos) { p -> PhotoLine(p, model, Modifier.padding(top = 14.dp - Tramio.look.cardGap)) }
        }
    }
}

/** What the makers of the letters, icons and libraries ask to be passed on with them. */
@Composable
private fun Licences(model: AppModel, top: Dp, bottom: Dp, back: () -> Unit, onClose: () -> Unit) {
    var all by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    LaunchedEffect(model) { all = model.store.bytes("licences.txt").decodeToString().split('\u000c').map { it.lines() } }
    Tramio.look.Page(Tramio.text.licences, top, back, onClose) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge + 2.dp, end = Edge, top = 4.dp, bottom = bottom + 30.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (one in all) {
                item { Text(one.first(), Tramio.type.strong, modifier = Modifier.padding(top = 14.dp)) }
                items(one.drop(1)) { Text(it, Tramio.type.small, Tramio.colors.soft) }
            }
        }
    }
}

@Composable
private fun Source(text: String, url: String, model: AppModel) = Text(text, Tramio.type.body, modifier = Modifier.press { model.phone.open(url) }.padding(vertical = 5.dp))

@Composable
private fun PhotoLine(p: Photo, model: AppModel, modifier: Modifier) = Text("${p.caption[model.language]}. ${Tramio.text.photo} ${p.author}, ${p.licence}", Tramio.type.small, Tramio.colors.soft, modifier.press { model.phone.open(p.source) }.padding(horizontal = 2.dp))
