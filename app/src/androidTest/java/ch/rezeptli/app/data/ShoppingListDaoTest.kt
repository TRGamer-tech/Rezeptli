package ch.rezeptli.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rezeptli.app.data.local.RezeptliDatabase
import ch.rezeptli.app.data.local.dao.ShoppingListDao
import ch.rezeptli.app.data.local.entity.ShoppingItemEntity
import ch.rezeptli.app.domain.model.IngredientCategory
import ch.rezeptli.app.domain.model.IngredientUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Was die Einkaufsliste vergisst und was nicht - mit echtem SQLite. */
@RunWith(AndroidJUnit4::class)
class ShoppingListDaoTest {
    private lateinit var database: RezeptliDatabase
    private lateinit var dao: ShoppingListDao

    @Before
    fun setUp() {
        database = Room
            .inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext<Context>(),
                RezeptliDatabase::class.java,
            ).build()
        dao = database.shoppingListDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun posten(id: Long, name: String, fromPlan: Boolean, isChecked: Boolean = false, price: Double? = null) =
        ShoppingItemEntity(
            id = id,
            name = name,
            matchKey = name.lowercase(),
            amount = null,
            unit = IngredientUnit.NONE,
            category = IngredientCategory.SONSTIGES,
            isChecked = isChecked,
            isManual = !fromPlan,
            sourceNote = null,
            addedAt = 1L,
            price = price,
            fromPlan = fromPlan,
        )

    private val reis = posten(1L, "Reis", fromPlan = true, isChecked = true, price = 3.4)
    private val lachs = posten(2L, "Lachs", fromPlan = true, price = 7.9)
    private val kaffee = posten(3L, "Kaffee", fromPlan = false, isChecked = true)
    private val seife = posten(4L, "Seife", fromPlan = false)

    private suspend fun sichtbar() = dao.items().map { it.name }

    @Test
    fun erledigteEntfernenBlendetPlanpostenAusUndLoeschtEigene() = runTest {
        dao.insert(listOf(reis, lachs, kaffee, seife))

        dao.removeAll(onlyChecked = true)

        assertEquals(listOf("Lachs", "Seife"), sichtbar())
        assertEquals(listOf("Lachs", "Seife"), dao.observeItems().first().map { it.name })
        assertEquals(2, dao.observeOpenCount().first())
        assertEquals(setOf("Reis", "Lachs", "Seife"), dao.everything().map { it.name }.toSet())
        // Der Reis ist gekauft - die Woche kostet deshalb nicht weniger.
        assertEquals(11.3, dao.observePlanCost().first(), 0.001)
    }

    @Test
    fun dieGanzeListeLeerenVergisstNurEigenes() = runTest {
        dao.insert(listOf(reis, lachs, kaffee, seife))

        dao.removeAll(onlyChecked = false)

        assertEquals(emptyList<String>(), sichtbar())
        assertEquals(0, dao.observeOpenCount().first())
        assertEquals(setOf("Reis", "Lachs"), dao.everything().map { it.name }.toSet())
        assertEquals(11.3, dao.observePlanCost().first(), 0.001)
    }

    @Test
    fun ohnePlanKostetDerPlanNichts() = runTest {
        dao.insert(listOf(seife.copy(price = 2.0)))

        assertEquals(0.0, dao.observePlanCost().first(), 0.001)
    }

    @Test
    fun einEinzelnerPostenLaesstSichZurueckholen() = runTest {
        dao.insert(listOf(reis, kaffee))

        dao.remove(reis.id)
        dao.remove(kaffee.id)
        assertEquals(emptyList<String>(), sichtbar())

        dao.setRemoved(reis.id, removed = false)
        dao.insert(listOf(kaffee))

        assertEquals(setOf(reis, kaffee), dao.everything().toSet())
    }

    @Test
    fun beimAendernBehaltenBestehendeZeilenIhreNummer() = runTest {
        dao.insert(listOf(reis.copy(isRemoved = true), kaffee))

        dao.change { vorher ->
            // Auch Ausgeblendetes ist dabei - sonst ginge es beim Zurueckschreiben verloren.
            assertEquals(setOf("Reis", "Kaffee"), vorher.map { it.name }.toSet())
            vorher + seife.copy(id = 0L)
        }

        assertEquals(setOf("Kaffee", "Seife"), sichtbar().toSet())
        assertEquals(
            setOf(1L, 3L),
            dao
                .everything()
                .filter { it.name != "Seife" }
                .map { it.id }
                .toSet(),
        )
    }

    @Test
    fun derPlanTauschtNurSeineEigenenPosten() = runTest {
        dao.insert(listOf(reis.copy(isRemoved = true), lachs, kaffee))

        database.planDao().replacePlan(emptyList()) { vorher ->
            assertEquals(setOf("Reis", "Lachs"), vorher.map { it.name }.toSet())
            listOf(vorher.first { it.name == "Reis" }, posten(0L, "Linsen", fromPlan = true))
        }

        assertEquals(setOf("Kaffee", "Linsen"), sichtbar().toSet())
        assertEquals(reis.copy(isRemoved = true), dao.everything().first { it.name == "Reis" })
    }
}
