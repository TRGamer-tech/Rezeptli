package ch.rezeptli.app.data.repository

import ch.rezeptli.app.data.local.PhotoStorage
import ch.rezeptli.app.data.local.dao.RecipeDao
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class RecipeRepositoryImplTest {
    private val dao: RecipeDao = mockk(relaxed = true)
    private val fotos: PhotoStorage = mockk(relaxed = true)
    private val sammlung = RecipeRepositoryImpl(dao, fotos, Dispatchers.Unconfined)

    @Test
    fun `verschwindet ein Rezept mit dem alten Plan, geht sein Foto mit`() = runTest {
        // Selbst erfasst und entfernt, waehrend es im Plan stand - frueher blieb das Foto fuer immer liegen.
        coEvery { dao.takeOutUnusedPlanRecipes() } returns listOf("file:///fotos/gratin.jpg")

        sammlung.deleteUnusedPlanRecipes()

        coVerify(exactly = 1) { fotos.deletePhoto("file:///fotos/gratin.jpg") }
    }
}
