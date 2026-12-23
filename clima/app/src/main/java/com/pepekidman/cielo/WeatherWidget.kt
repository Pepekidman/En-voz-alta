package com.pepekidman.cielo

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class WeatherWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        val w = Repo.cached(c)
        ids.forEach { m.updateAppWidget(it, build(c, m, it, w)) }
        RefreshWorker.schedule(c, soon = w == null || nowSec() - w.fetchedAt > 3600)
    }

    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) {
        m.updateAppWidget(id, build(c, m, id, Repo.cached(c)))
    }

    override fun onDisabled(c: Context) = RefreshWorker.cancel(c)

    companion object {
        /** Tamaño mínimo (dp) desde el que se usa cada diseño, de menor a mayor. */
        val LAYOUTS = listOf(
            SizeF(110f, 40f) to R.layout.widget_strip,
            SizeF(110f, 108f) to R.layout.widget_small,
            SizeF(230f, 146f) to R.layout.widget_medium,
            SizeF(230f, 290f) to R.layout.widget_large,
        )

        fun renderAll(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            val w = Repo.cached(c)
            m.getAppWidgetIds(ComponentName(c, WeatherWidget::class.java)).forEach { m.updateAppWidget(it, build(c, m, it, w)) }
        }

        private fun build(c: Context, m: AppWidgetManager, id: Int, w: Weather?): RemoteViews {
            if (Build.VERSION.SDK_INT >= 31) return RemoteViews(LAYOUTS.associate { (s, l) -> s to views(c, l, w, nowSec()) })
            val o = m.getAppWidgetOptions(id)
            val width = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val height = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            val layout = LAYOUTS.lastOrNull { (s, _) -> width >= s.width && height >= s.height }?.second
                ?: if (width == 0) R.layout.widget_medium else R.layout.widget_strip
            return views(c, layout, w, nowSec())
        }

        fun views(c: Context, layout: Int, w: Weather?, now: Long): RemoteViews {
            val v = RemoteViews(c.packageName, layout)
            v.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            val hasHours = layout == R.layout.widget_medium || layout == R.layout.widget_large
            val hours = if (hasHours) w?.nextHours(now, 6).orEmpty() else emptyList()
            // Sin datos, o tan viejos que el pronóstico ya terminó: invita a abrir la app.
            if (w == null || w.today(now) == null) {
                v.setTextViewText(R.id.place, "Cielo")
                v.setTextViewText(R.id.temp, "--°")
                v.setTextViewText(R.id.range, "Toca para actualizar")
                if (layout != R.layout.widget_strip) v.setTextViewText(R.id.cond, "Sin datos")
            } else {
                val n = w.at(now)
                val d = w.today(now)!!
                val text = Sky.text(n.code)
                v.setInt(android.R.id.background, "setBackgroundResource", Sky.of(n.code).background(n.isDay))
                v.setTextViewText(R.id.place, w.place.name)
                v.setTextViewText(R.id.temp, n.temp.deg())
                v.setImageViewResource(R.id.icon, Sky.icon(n.code, n.isDay))
                v.setTextViewText(
                    R.id.range,
                    if (layout == R.layout.widget_strip) "${d.max.deg()} / ${d.min.deg()}" else "Máx ${d.max.deg()} · Mín ${d.min.deg()}",
                )
                if (layout != R.layout.widget_strip) v.setTextViewText(R.id.cond, text)
                v.setContentDescription(
                    android.R.id.background,
                    "${w.place.name}: ${n.temp.deg()}, $text. Máxima ${d.max.deg()}, mínima ${d.min.deg()}",
                )
            }
            if (hasHours) H.forEachIndexed { i, (t, icon, value) ->
                val h = hours.getOrNull(i)
                v.setTextViewText(t, if (h == null) "" else if (i == 0) "Ahora" else "${w!!.local(h.time).hour} h")
                v.setTextViewText(value, if (h == null) "" else if (i == 0) w!!.at(now).temp.deg() else h.temp.deg())
                v.setViewVisibility(icon, if (h == null) View.INVISIBLE else View.VISIBLE)
                if (h != null) {
                    val s = if (i == 0) w!!.at(now) else h
                    v.setImageViewResource(icon, Sky.icon(s.code, s.isDay))
                }
            }
            if (layout == R.layout.widget_large) {
                val days = w?.daysFrom(now)?.drop(1).orEmpty()
                D.forEachIndexed { i, r ->
                    val d = days.getOrNull(i)
                    v.setViewVisibility(r[0], if (d == null) View.INVISIBLE else View.VISIBLE)
                    if (d != null) {
                        v.setTextViewText(r[1], w!!.dayName(d.date, now))
                        v.setImageViewResource(r[2], Sky.icon(d.code, true))
                        v.setTextViewText(r[3], d.rainProb?.takeIf { it >= 10 }?.let { "$it %" } ?: "")
                        v.setTextViewText(r[4], "${d.max.deg()}  ${d.min.deg()}")
                    }
                }
            }
            return v
        }

        private val H = listOf(
            Triple(R.id.h0_t, R.id.h0_i, R.id.h0_v), Triple(R.id.h1_t, R.id.h1_i, R.id.h1_v),
            Triple(R.id.h2_t, R.id.h2_i, R.id.h2_v), Triple(R.id.h3_t, R.id.h3_i, R.id.h3_v),
            Triple(R.id.h4_t, R.id.h4_i, R.id.h4_v), Triple(R.id.h5_t, R.id.h5_i, R.id.h5_v),
        )
        private val D = listOf(
            listOf(R.id.d0, R.id.d0_t, R.id.d0_i, R.id.d0_p, R.id.d0_v), listOf(R.id.d1, R.id.d1_t, R.id.d1_i, R.id.d1_p, R.id.d1_v),
            listOf(R.id.d2, R.id.d2_t, R.id.d2_i, R.id.d2_p, R.id.d2_v), listOf(R.id.d3, R.id.d3_t, R.id.d3_i, R.id.d3_p, R.id.d3_v),
        )
    }
}

/** Mantiene el widget al día, sólo con conexión y sólo mientras haya un widget puesto. */
class RefreshWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = try {
        Repo.refresh(applicationContext)
        Result.success()
    } catch (e: UserError) {
        // Redibuja igual: avanza la hora con el pronóstico guardado.
        WeatherWidget.renderAll(applicationContext)
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(c: Context, soon: Boolean) {
            val wm = WorkManager.getInstance(c)
            wm.enqueueUniquePeriodicWork(
                "clima", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RefreshWorker>(30, TimeUnit.MINUTES).setConstraints(online).build(),
            )
            if (soon) wm.enqueueUniqueWork(
                "clima-ya", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(online).build(),
            )
        }

        fun cancel(c: Context) {
            WorkManager.getInstance(c).cancelUniqueWork("clima")
        }
    }
}
