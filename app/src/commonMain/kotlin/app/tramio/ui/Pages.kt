package app.tramio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.live.Zbiorkom
import app.tramio.core.network.Mode
import app.tramio.core.network.Pattern
import app.tramio.core.story.Language
import app.tramio.core.story.Photo
import app.tramio.model.AppModel
import kotlin.math.roundToInt

private val Edge = 20.dp

@Composable
private fun PageHead(title: String, top: Dp, back: (() -> Unit)?, onClose: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = top + 14.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    if (back != null) RoundButton(Icons.ArrowLeft, Tramio.text.chooseLine, size = 40.dp, color = Tramio.colors.fill, raised = false, onClick = back)
    Text(title, Tramio.type.title, modifier = Modifier.weight(1f), lines = 1)
    RoundButton(Icons.Close, Tramio.text.done, size = 40.dp, color = Tramio.colors.fill, raised = false, onClick = onClose)
}

/** Every line of the city, for riders who know better than the app, or who are at home. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Lines(model: AppModel, top: Dp, bottom: Dp, onClose: () -> Unit) {
    var line by remember { mutableStateOf<Pair<String, Mode>?>(null) }
    BackHandler(line != null) { line = null }
    val chosen = line
    if (chosen != null) Directions(model, chosen.first, chosen.second, top, bottom, { line = null }, onClose)
    else {
        var query by remember { mutableStateOf("") }
        val all = remember(model) { model.network.patterns.map { it.line to it.mode }.distinct() }
        val told = remember(model) { model.linesWithStories }
        val shown = remember(query) { all.filter { it.first.startsWith(query.trim(), ignoreCase = true) } }
        Column(Modifier.fillMaxSize()) {
            PageHead(Tramio.text.chooseLine, top, null, onClose)
            Search(query) { query = it }
            Text(Tramio.text.storyLines, Tramio.type.label, Tramio.colors.soft, Modifier.padding(start = Edge + 2.dp, top = 12.dp))
            LazyVerticalGrid(GridCells.Adaptive(72.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge, end = Edge, top = 14.dp, bottom = bottom + 30.dp), verticalArrangement = Arrangement.spacedBy(9.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                for (mode in Mode.entries) {
                    val some = shown.filter { it.second == mode }
                    items(some, key = { "$mode${it.first}" }) { (name, m) ->
                        Box(Modifier.press { line = name to m }.background(if (name in told) Tramio.colors.of(m).copy(alpha = if (Tramio.colors.dark) 0.22f else 0.1f) else Tramio.colors.fill, Smooth(14.dp)).heightIn(min = 50.dp).fillMaxWidth(), Alignment.Center) {
                            Text(name, Tramio.type.strong, if (name in told) Tramio.colors.of(m) else Tramio.colors.soft, lines = 1)
                        }
                    }
                    if (some.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(6.dp)) }
                }
                if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text(Tramio.text.noSuchLine, color = Tramio.colors.soft) }
            }
        }
    }
}

@Composable
private fun Search(query: String, onChange: (String) -> Unit) = Row(
    Modifier.padding(horizontal = Edge).fillMaxWidth().background(Tramio.colors.fill, Smooth(15.dp)).heightIn(min = 48.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Icon(Icons.Search, Tramio.colors.soft, 18.dp)
    Box(Modifier.weight(1f)) {
        val label = Tramio.text.searchLine
        // The words lie under the field, so the field itself has to say what it is for.
        if (query.isEmpty()) Text(label, color = Tramio.colors.soft, modifier = Modifier.clearAndSetSemantics {})
        @Suppress("DEPRECATION")
        BasicTextField(query, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label }, textStyle = Tramio.type.body.copy(color = Tramio.colors.ink), singleLine = true, cursorBrush = SolidColor(Tramio.colors.me), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search))
    }
}

@Composable
private fun Directions(model: AppModel, line: String, mode: Mode, top: Dp, bottom: Dp, back: () -> Unit, onClose: () -> Unit) = Column(Modifier.fillMaxSize()) {
    // One entry per destination: the run that is made most often.
    val ways = remember(line) {
        model.network.line(line).groupBy { it.headsign }.values
            .map { same -> same.maxBy { p -> p.starts.values.maxOfOrNull { it.size } ?: 0 } }
            .sortedByDescending { p -> p.starts.values.maxOfOrNull { it.size } ?: 0 }
            // Runs to the depot are for the vehicle, not for a rider choosing a direction.
            .let { all -> all.filterNot { it.headsign.startsWith("Zjazd") }.ifEmpty { all } }.take(6)
    }
    PageHead(if (mode == Mode.TRAM) "Tramwaj $line".takeIf { model.language == Language.PL } ?: "Tram $line" else "Autobus $line".takeIf { model.language == Language.PL } ?: "Bus $line", top, back, onClose)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge, end = Edge, top = 4.dp, bottom = bottom + 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(ways, key = { it.id }) { Way(model, it, onClose) }
    }
}

@Composable
private fun Way(model: AppModel, p: Pattern, onClose: () -> Unit) {
    val t = Tramio.text
    val c = Tramio.colors
    val stories = remember(p, model.language) { model.stories(p) }
    Column(Modifier.fillMaxWidth().background(c.fill, Smooth(26.dp)).padding(18.dp)) {
        Text(t.towards, Tramio.type.label, c.soft)
        Text(p.headsign, Tramio.type.heading, lines = 1)
        Text("${p.stops.first().name}  ·  ${t.minutes((p.seconds / 60).roundToInt())}  ·  ${if (stories.isEmpty()) t.noStories.lowercase() else t.stories(stories.size)}", Tramio.type.label, c.soft, Modifier.padding(top = 3.dp), lines = 1)
        if (stories.isNotEmpty()) Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
            stories.filter { it.story.photo != null }.take(5).forEach { Thumb(it.story.photo, c.of(p.mode), 50.dp) }
        }
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(10.dp)) {
            BigButton(t.ride, c.of(p.mode), if (c.dark) Color(0xFF141418) else Color.White, modifier = Modifier.weight(1f)) { model.begin(p); onClose() }
            if (stories.isNotEmpty()) BigButton(t.rehearse, c.sheet, c.ink, modifier = Modifier.weight(1f)) {
                // Straight to the first story: nobody at home waits for a bus.
                val from = p.alongAt((stories.first().start - 6).coerceAtLeast(0.0))
                model.rehearse(p, from)
                onClose()
            }
        }
    }
}

@Composable
fun Settings(model: AppModel, top: Dp, bottom: Dp, onClose: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val t = Tramio.text
    val c = Tramio.colors
    var known by remember { mutableStateOf(model.heardCount) }
    val photos = remember(model) { model.library.stories.flatMap { listOfNotNull(it.photo, it.then) }.distinctBy { it.source }.sortedBy { it.author } }
    PageHead(t.settings, top, null, onClose)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Edge, end = Edge, top = 4.dp, bottom = bottom + 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Group { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(t.language, Tramio.type.strong); Languages(model) } } }
        item {
            Group {
                Text(t.heard(known), Tramio.type.body)
                if (known > 0) Text(t.forget, Tramio.type.strong, c.me, Modifier.press { model.forgetHeard(); known = 0 }.padding(top = 10.dp))
            }
        }
        item { Group { Text(t.battery, Tramio.type.body); Text(t.voiceNote(model.library.voice), Tramio.type.body, c.soft, Modifier.padding(top = 8.dp)) } }
        item { Text(t.sources, Tramio.type.heading, modifier = Modifier.padding(start = 2.dp, top = 14.dp)) }
        item {
            Group {
                Source(t.dataFrom, Zbiorkom.HOME, model)
                Source("© OpenStreetMap (ODbL), Protomaps", "https://www.openstreetmap.org/copyright", model)
                Source("Zarząd Transportu Miejskiego w Warszawie, ${model.network.version.take(10)}", "https://www.wtp.waw.pl", model)
                Source("GTFS: Mikołaj Kuranowski", "https://mkuran.pl/gtfs/", model)
                Source("Tramio ${model.phone.version}, AGPL-3.0", "https://github.com/zipos/tramio", model)
            }
        }
        items(photos) { p -> PhotoLine(p, model) }
    }
}

@Composable
private fun Group(content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().background(Tramio.colors.fill, Smooth(22.dp)).padding(18.dp)) { content() }

@Composable
private fun Languages(model: AppModel) = Row(Modifier.background(Tramio.colors.sheet, Smooth(13.dp)).padding(3.dp)) {
    for (l in Language.entries) {
        val on = l == model.language
        Text(if (l == Language.PL) "Polski" else "English", Tramio.type.label, if (on) Tramio.colors.sheet else Tramio.colors.ink, Modifier.press { model.choose(l) }.background(if (on) Tramio.colors.ink else Color.Transparent, Smooth(10.dp)).padding(horizontal = 14.dp, vertical = 9.dp))
    }
}

@Composable
private fun Source(text: String, url: String, model: AppModel) = Text(text, Tramio.type.body, modifier = Modifier.press { model.phone.open(url) }.padding(vertical = 5.dp))

@Composable
private fun PhotoLine(p: Photo, model: AppModel) = Text("${p.caption[model.language]}. ${Tramio.text.photo} ${p.author}, ${p.licence}", Tramio.type.small, Tramio.colors.soft, Modifier.press { model.phone.open(p.source) }.padding(horizontal = 2.dp))
