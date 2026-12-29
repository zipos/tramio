package app.tramio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import app.tramio.model.AppModel
import app.tramio.ui.AppleLook
import app.tramio.ui.LocalMapStandIn
import app.tramio.ui.Look
import app.tramio.ui.MapStandIn
import app.tramio.ui.MaterialLook
import app.tramio.ui.Root
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.jetbrains.skia.Bitmap
import org.jetbrains.skiko.MainUIDispatcher

/** The real screens in a scene without a window, under a finger. */
class SheetTest {
    private class Hand(val phone: LaptopPhone, val model: AppModel, look: Look, scope: CoroutineScope, private val frame: Int) {
        var ms = 0L
        val scene = ImageComposeScene(412, 915, Density(1f), scope.coroutineContext) {
            CompositionLocalProvider(LocalMapStandIn provides MapStandIn { _, _, _, _ -> Box(Modifier.fillMaxSize().background(Color.Magenta)) }) { Root(model, look, false) }
        }

        suspend fun pass(time: Int) { var left = time; while (left > 0) { ms += frame; left -= frame; scene.render(ms * 1_000_000); yield(); yield() } }

        /** Pulls from one height to another in 0.3 s, like somebody in a hurry. The phone draws when it can. */
        suspend fun pull(from: Float, to: Float, meanwhile: (at: Int) -> Unit) {
            val began = ms
            fun send(what: PointerEventType, y: Float, at: Long) = scene.sendPointerEvent(what, Offset(200f, y), timeMillis = began + at, type = PointerType.Touch)
            send(PointerEventType.Press, from, 0)
            for (t in 10L..300L step 10) {
                while (ms + frame <= began + t) pass(frame)
                send(PointerEventType.Move, from + (to - from) * t / 300, t)
                meanwhile(t.toInt())
            }
            send(PointerEventType.Release, to, 300)
            while (ms < began + 300) pass(frame)
        }

        /** True if the sheet covers the map nearly up to the top. */
        fun tall(): Boolean {
            val at = Bitmap.makeFromImage(scene.render(ms * 1_000_000)).asComposeImageBitmap().toPixelMap()[3, 330]
            return at != Color.Magenta
        }
    }

    @Test fun theSheetFollowsTheFingerWhateverHappensInIt() {
        val lost = mutableListOf<String>()
        for ((name, look) in listOf("apple" to AppleLook, "material" to MaterialLook { if (it) darkColorScheme() else lightColorScheme() })) for (frame in listOf(16, 600)) for (wait in -240..960 step 240) runBlocking(MainUIDispatcher) {
            val phone = LaptopPhone(File(System.getProperty("content"))).apply { clock = 1_798_540_200_000 }
            val model = AppModel(phone, this)
            model.load()
            val p = model.network.line("716").filter { it.headsign.contains("Piast") }.maxBy { p -> p.starts.values.maxOf { it.size } }
            model.rehearse(p, p.alongAt(model.stories(p).first().start - 3))
            fun second() { phone.clock += 1000; phone.voice.pass(1.0); model.tick() }
            while (model.ride?.speaking == null) second()
            val hand = Hand(phone, model, look, this, frame)
            hand.pass(3000)
            assertFalse(hand.tall())
            // The story ends, before the finger comes or while it is pulling, and its card makes room for the next one.
            fun end() { while (model.ride?.speaking != null) second() }
            if (wait >= 0) { end(); hand.pass(wait) }
            hand.pull(700f, 200f) { if (it == -wait) end() }
            assertNull(model.ride?.speaking)
            hand.pass(2500)
            if (!hand.tall()) lost += "$name, a picture every $frame ms, $wait ms after the story"
            hand.scene.close()
        }
        assertEquals(emptyList(), lost)
    }
}
