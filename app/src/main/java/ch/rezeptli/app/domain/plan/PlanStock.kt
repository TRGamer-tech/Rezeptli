package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Recipe

/**
 * Der Vorrat an geladenen Rezepten, der einen Neustart der App uebersteht.
 *
 * Ohne ihn lud der erste Tausch nach jedem Start vierzig Rezeptseiten, um eine einzige Mahlzeit zu
 * ersetzen - und alles, was schon geladen, aber noch nicht gebraucht war, war verloren.
 */
interface PlanStock {
    /** Leer, wenn nichts Brauchbares da ist. Dann wird eben neu geladen. */
    suspend fun read(): List<Recipe>

    suspend fun write(recipes: List<Recipe>)
}
