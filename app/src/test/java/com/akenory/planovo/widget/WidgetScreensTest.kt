package com.akenory.planovo.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.akenory.planovo.core.calc.Forecast
import com.akenory.planovo.core.io.PlanovoFile
import com.akenory.planovo.core.model.withBuiltInCalendar
import com.akenory.planovo.ui.edit.find
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Снимки виджетов (ТЗ дизайна 10): Glance собирает RemoteViews, Robolectric их раскладывает и рисует —
 * так виджет видно без телефона. Обои — тёмно-синие, как на макете. Не вышло нарисовать (Robolectric
 * не всё умеет из RemoteViews) — тест не падает, а кладёт рядом со снимками текст ошибки.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WidgetScreensTest {
    private val budget = PlanovoFile.decode(
        requireNotNull(javaClass.getResource("/golden/demo.planovo.json")) { "нет эталонного файла" }.readText(),
    ).withBuiltInCalendar()
    private val forecast = Forecast(budget, today = LocalDate(2026, 10, 8))
    private val model = WidgetModel.of(forecast, hide = false)

    /** Виджет с готовыми данными — без базы приложения. */
    /** Обычный день (не трудный): сумма на день 1 800, потрачено 560 — дуга кольца салатовая, на две трети. */
    private val normal = model.copy(
        balance = com.akenory.planovo.core.Money(4_830_000),
        balanceZone = com.akenory.planovo.core.calc.Zone.OK,
        daily = model.daily?.copy(plan = com.akenory.planovo.core.Money(5_400_000), spentBefore = com.akenory.planovo.core.Money.ZERO,
            perDay = com.akenory.planovo.core.Money(180_000), spentToday = com.akenory.planovo.core.Money(56_000), adjust = com.akenory.planovo.core.Money.ZERO),
    )

    private class Preview(private val model: WidgetModel, private val small: Boolean) : GlanceAppWidget() {
        override val sizeMode: SizeMode = SizeMode.Exact

        override suspend fun provideGlance(context: Context, id: GlanceId) {
            provideContent { if (small) SmallContent(model, LocalSize.current) else BigContent(model, LocalSize.current) }
        }
    }

    @OptIn(ExperimentalGlanceApi::class)
    private fun shot(name: String, size: DpSize, small: Boolean = false, model: WidgetModel = this.model) {
        val context: Context = ApplicationProvider.getApplicationContext()
        val dir = File("build/screens").apply { mkdirs() }
        runCatching {
            val views = runBlocking { Preview(model, small).compose(context, size = size) }
            val parent = FrameLayout(context)
            val view = views.apply(context, parent)
            val density = context.resources.displayMetrics.density
            val w = (size.width.value * density).toInt()
            val h = (size.height.value * density).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, w, h)
            val pad = (24 * density).toInt()
            val bitmap = Bitmap.createBitmap(w + pad * 2, h + pad * 2, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(android.graphics.Color.rgb(0x3E, 0x50, 0x68))
            canvas.translate(pad.toFloat(), pad.toFloat())
            view.draw(canvas)
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { e ->
            File(dir, "$name-error.txt").writeText(e.stackTraceToString())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun big4x2() = shot("80-widget-4x2", DpSize(360.dp, 200.dp))

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun big4x3() = shot("81-widget-4x3", DpSize(360.dp, 300.dp))

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun bigLow() = shot("82-widget-low", DpSize(360.dp, 100.dp))

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun small() = shot("83-widget-small", DpSize(180.dp, 90.dp), small = true)

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun normal4x2() = shot("80b-widget-4x2-normal", DpSize(360.dp, 200.dp), model = normal)

    @Test
    @Config(qualifiers = "w400dp-h900dp-xxhdpi")
    fun normalSmall() = shot("83b-widget-small-normal", DpSize(180.dp, 90.dp), small = true, model = normal)

    @Test
    @Config(qualifiers = "w400dp-h900dp-night-xxhdpi")
    fun normal4x3Dark() = shot("84b-widget-4x3-dark-normal", DpSize(360.dp, 300.dp), model = normal)

    @Test
    @Config(qualifiers = "w400dp-h900dp-night-xxhdpi")
    fun big4x3Dark() = shot("84-widget-4x3-dark", DpSize(360.dp, 300.dp))

    /** Касание квадратика находит ту же операцию после пересчёта. */
    @Test
    fun todayRefsFindOperations() {
        org.junit.Assert.assertTrue("сегодня есть операции", model.todayOps.isNotEmpty())
        model.todayOps.forEach { op ->
            val ref = decodeRef(op.ref)
            assertNotNull("ссылка ${op.ref}", ref)
            val found = forecast.find(ref!!)
            assertNotNull("операция ${op.ref}", found)
            assertEquals(op.ref, encodeRef(com.akenory.planovo.ui.edit.OpRef.of(found!!)))
        }
    }
}
