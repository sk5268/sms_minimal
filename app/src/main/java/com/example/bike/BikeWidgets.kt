package com.example.bike

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.RemoteViews
import com.example.ACTION_OPEN_BIKE
import com.example.MainActivity
import com.example.R
import com.example.finance.Bike
import com.example.finance.FinanceRepository
import com.example.finance.VehicleEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale

/** The two "Add fuel" home-screen widgets. Plain buttons: a tap opens [AddFuelActivity]. */
class BikeStripWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = BikeWidgets.refresh(context)
}

class BikeTileWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = BikeWidgets.refresh(context)
}

object BikeWidgets {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Redraws every placed widget from the current vehicle. Cheap and safe to call after any bike change. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        val strips = manager.getAppWidgetIds(ComponentName(app, BikeStripWidget::class.java))
        val tiles = manager.getAppWidgetIds(ComponentName(app, BikeTileWidget::class.java))
        if (strips.isEmpty() && tiles.isEmpty()) return
        scope.launch {
            val vehicle = runCatching { FinanceRepository.getInstance(app).getVehicles().firstOrNull { !it.archived } }.getOrNull()
            val summary = Summary.of(vehicle)
            if (strips.isNotEmpty()) manager.updateAppWidget(strips, strip(app, summary))
            if (tiles.isNotEmpty()) manager.updateAppWidget(tiles, tile(app, summary))
        }
    }

    /** What both widgets show, already worded. Pure so it is unit-tested. */
    data class Summary(
        val title: String,
        val oilLine: String,
        val kmLeftText: String,
        val progress: Int,
        val level: Bike.Level
    ) {
        companion object {
            fun of(vehicle: VehicleEntity?): Summary {
                if (vehicle == null) return Summary("Bike", "Add a vehicle in Finance setup", "–", 0, Bike.Level.OK)
                val oil = Bike.oilStatus(vehicle)
                    ?: return Summary(vehicle.name, "Set odometer and last oil change", "–", 0, Bike.Level.OK)
                val left = oil.kmLeft
                return Summary(
                    title = vehicle.name,
                    oilLine = if (left < 0) "Oil change overdue by ${km(-left)} km" else "Oil change in ${km(left)} km",
                    kmLeftText = km(kotlin.math.abs(left)),
                    progress = (oil.share * 100).toInt(),
                    level = oil.level
                )
            }

            private fun km(v: Double) = String.format(Locale("en", "IN"), "%,d", v.toLong())
        }
    }

    private fun levelColor(level: Bike.Level) = when (level) {
        Bike.Level.OK -> Color.parseColor("#32D74B")
        Bike.Level.SOON -> Color.parseColor("#FF9F0A")
        Bike.Level.OVERDUE -> Color.parseColor("#FF453A")
    }

    private fun addFuelIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 1, Intent(context, AddFuelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun openBikeIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 2,
        Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_BIKE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    internal fun strip(context: Context, s: Summary) = RemoteViews(context.packageName, R.layout.bike_widget_strip).apply {
        setTextViewText(R.id.bike_title, s.title)
        setTextViewText(R.id.bike_sub, s.oilLine)
        setTextColor(R.id.bike_sub, if (s.level == Bike.Level.OK) Color.parseColor("#8A8A93") else levelColor(s.level))
        setOnClickPendingIntent(R.id.bike_add_fuel, addFuelIntent(context))
        setOnClickPendingIntent(R.id.bike_root, openBikeIntent(context))
    }

    internal fun tile(context: Context, s: Summary) = RemoteViews(context.packageName, R.layout.bike_widget_tile).apply {
        setTextViewText(R.id.bike_title, s.title)
        setTextViewText(R.id.bike_km_left, s.kmLeftText)
        setTextViewText(R.id.bike_km_label, if (s.level == Bike.Level.OVERDUE) "KM OVERDUE" else "KM TO OIL CHANGE")
        setProgressBar(R.id.bike_progress, 100, s.progress, false)
        setColorStateList(R.id.bike_progress, "setProgressTintList", ColorStateList.valueOf(levelColor(s.level)))
        setOnClickPendingIntent(R.id.bike_add_fuel, addFuelIntent(context))
        setOnClickPendingIntent(R.id.bike_root, openBikeIntent(context))
    }
}
