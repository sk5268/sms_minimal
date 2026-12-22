package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.bike.BikeModel
import com.example.bike.BikeWidgets
import com.example.bike.fillRows
import com.example.finance.Bike
import com.example.finance.CategoryKind
import com.example.finance.FinanceDatabase
import com.example.finance.FinanceRepository
import com.example.finance.VehicleEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BikeTest {

    private val bike = VehicleEntity(
        name = "Xtreme 125R", ownerPersonId = 1,
        odometerKm = 12_320.0, lastOilDate = "2026-08-20", lastOilKm = 8_400.0, oilIntervalKm = 5000,
        serviceDueDate = "2027-02-14"
    )

    @Test
    fun oilStatusFollowsLastPlusInterval() {
        val s = Bike.oilStatus(bike)!!
        assertEquals(13_400.0, s.nextKm, 0.0)
        assertEquals(1_080.0, s.kmLeft, 0.0)
        assertEquals(Bike.Level.SOON, s.level)               // 3,920 of 5,000 km = 78 %
        assertEquals(Bike.Level.OK, Bike.oilStatus(bike.copy(odometerKm = 9_000.0))!!.level)
        assertEquals(Bike.Level.OVERDUE, Bike.oilStatus(bike.copy(odometerKm = 13_500.0))!!.level)
        assertEquals(1.0, Bike.oilStatus(bike.copy(odometerKm = 20_000.0))!!.share, 0.0)
    }

    @Test
    fun typedNextChangeOverridesInterval() {
        val s = Bike.oilStatus(bike.copy(nextOilKm = 12_000.0 + 1_000))!!
        assertEquals(13_000.0, s.nextKm, 0.0)
        assertNull(Bike.oilStatus(bike.copy(odometerKm = null)))
        assertNull(Bike.oilStatus(bike.copy(lastOilKm = null)))
    }

    @Test
    fun countdownsAndLevels() {
        val today = LocalDate.parse("2026-12-22")
        assertEquals(54L, Bike.daysToService(bike, today))
        assertEquals(124L, Bike.daysSinceOil(bike, today))
        assertNull(Bike.daysToService(bike.copy(serviceDueDate = null), today))
        assertEquals(Bike.Level.OK, Bike.serviceLevel(54))
        assertEquals(Bike.Level.SOON, Bike.serviceLevel(14))
        assertEquals(Bike.Level.OVERDUE, Bike.serviceLevel(-1))
    }

    @Test
    fun odometerRules() {
        assertNull(Bike.odometerError(null, 12_480.0))
        assertNull(Bike.odometerError(12_481.0, 12_480.0))
        assertNotNull(Bike.odometerError(12_480.0, 12_480.0))
        assertNotNull(Bike.odometerError(0.0, null))
        assertEquals(185.0, Bike.tripKm(12_665.0, 12_480.0)!!, 0.0)
        assertNull(Bike.tripKm(12_665.0, null))
        assertEquals(45.0, Bike.kmPerLitre(180.0, 4.0)!!, 0.0)
        assertNull(Bike.kmPerLitre(180.0, null))
    }

    @Test
    fun widgetSummaryWording() {
        assertEquals("Oil change in 1,080 km", BikeWidgets.Summary.of(bike).oilLine)
        val over = BikeWidgets.Summary.of(bike.copy(odometerKm = 13_500.0))
        assertEquals("Oil change overdue by 100 km", over.oilLine)
        assertEquals(Bike.Level.OVERDUE, over.level)
        assertTrue(BikeWidgets.Summary.of(null).oilLine.startsWith("Add a vehicle"))
        assertTrue(BikeWidgets.Summary.of(bike.copy(lastOilKm = null)).oilLine.startsWith("Set odometer"))
    }

    @Test
    fun turntableShowsForLoneBikeOrXtreme() {
        assertTrue(BikeModel.appliesTo(bike.copy(name = "Scooter"), activeCount = 1))
        assertTrue(!BikeModel.appliesTo(bike.copy(name = "Scooter"), activeCount = 2))
        assertTrue(BikeModel.appliesTo(bike, activeCount = 2))
    }

    @Test
    fun quickFuelUpdatesOdometerTripAndMileage() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = FinanceRepository.getInstance(context)
        val dao = FinanceDatabase.getInstance(context).financeDao()
        dao.resetAll(includeSetup = true)       // the singleton DB may hold another test's vehicles
        repo.init()
        val me = dao.getForOptions().first()
        val id = repo.addVehicle("Xtreme", ownerPersonId = me.personId)
        dao.updateVehicle(dao.getVehicle(id)!!.copy(odometerKm = 12_000.0, lastOilKm = 8_400.0))

        val first = repo.saveQuickFuel("500", "12180") as FinanceRepository.QuickFuelResult.Saved
        assertEquals(180.0, first.tripKm!!, 0.0)
        assertNull(first.kmPerLitre)                       // nothing before it to pair with
        assertEquals(12_180.0, dao.getVehicle(id)!!.odometerKm!!, 0.0)

        val second = repo.saveQuickFuel("460", "12400") as FinanceRepository.QuickFuelResult.Saved
        assertEquals(220.0, second.tripKm!!, 0.0)
        val litresFirst = 500.0 / dao.fuelFills(id).first().pricePerLitre!!
        assertEquals(220.0 / litresFirst, second.kmPerLitre!!, 1e-6)

        // A reading at or below the last one is refused and nothing is saved.
        val before = dao.fuelFills(id).size
        assertTrue(repo.saveQuickFuel("300", "12400") is FinanceRepository.QuickFuelResult.Failed)
        assertEquals(before, dao.fuelFills(id).size)

        // Odometer is optional: the amount alone logs a fill and leaves the reading alone.
        assertTrue(repo.saveQuickFuel("200", "") is FinanceRepository.QuickFuelResult.Saved)
        assertEquals(12_400.0, dao.getVehicle(id)!!.odometerKm!!, 0.0)
        assertEquals(CategoryKind.FUEL, dao.getCategories().first { it.id == dao.fuelFills(id).last().categoryId }.kind)

        val rows = fillRows(dao.fuelFills(id))
        assertEquals(3, rows.size)
        assertEquals(dao.fuelFills(id).last().id, rows.first().expense.id)   // newest first

        // The repository database is a process-wide singleton: leave nothing behind for other tests.
        dao.resetAll(includeSetup = true)
    }
}
