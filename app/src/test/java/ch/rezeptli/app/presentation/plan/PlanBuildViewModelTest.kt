package ch.rezeptli.app.presentation.plan

import android.database.sqlite.SQLiteFullException
import app.cash.turbine.test
import ch.rezeptli.app.domain.plan.GeneratePlanUseCase
import ch.rezeptli.app.domain.plan.PlanFailure
import ch.rezeptli.app.domain.plan.PlanOutcome
import ch.rezeptli.app.util.MainDispatcherExtension
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** Der Bildschirm, der die Woche baut - und sagt, woran es lag, wenn es nicht klappt. */
class PlanBuildViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val generatePlan = mockk<GeneratePlanUseCase>()

    @Test
    fun `auf einem vollen Telefon stuerzt das Bauen nicht ab, und ein zweiter Anlauf geht`() = runTest {
        // Gespeichert werden ein Dutzend Rezepte, der Plan und der Einkauf - wenn es irgendwo
        // am Platz scheitert, dann hier.
        coEvery { generatePlan(any(), any()) } throws
            SQLiteFullException("database or disk is full") andThen
            PlanOutcome.Built(mockk())

        val viewModel = PlanBuildViewModel(generatePlan)
        assertEquals(PlanFailure.NOT_SAVED, viewModel.uiState.value.failure)

        viewModel.events.test {
            viewModel.onRetry()
            assertEquals(PlanBuildEvent.Built, awaitItem())
        }
        assertNull(viewModel.uiState.value.failure)
    }
}
