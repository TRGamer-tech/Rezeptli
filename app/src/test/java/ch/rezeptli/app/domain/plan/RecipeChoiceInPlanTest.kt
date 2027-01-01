package ch.rezeptli.app.domain.plan

import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.Mood
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * Woraus der Wochenplan entsteht: aus haeufig Gekochtem, aus der Sammlung, nur aus Neuem.
 *
 * Gewuenscht war, den Zufall lenken zu koennen - der Plan brachte zu viel Beliebiges.
 */
class RecipeChoiceInPlanTest {
    private val classifier = RecipeClassifier()
    private val generator = PlanGenerator(ShoppingListAggregator())
    private val tag = 24L * 60 * 60 * 1_000
    private val heute = 1_000 * tag

    private fun gericht(
        title: String,
        id: Long = 0L,
        inCollection: Boolean = true,
        cookCount: Int = 0,
        lastCookedAt: Long? = null,
        gramm: Double = 500.0,
        zutat: String = "Kartoffeln",
        minuten: Int = 30,
    ): PlanCandidate {
        val recipe = Recipe(
            id = id,
            title = title,
            instructions = "In der Pfanne braten.",
            ingredients = listOf(
                Ingredient(name = zutat, amount = gramm, unit = IngredientUnit.GRAMM),
                Ingredient(name = "Butter", amount = 20.0, unit = IngredientUnit.GRAMM),
            ),
            prepTimeMinutes = minuten,
            servings = 2,
            sourceUrl = "https://beispiel.ch/${title.lowercase().replace(' ', '-')}",
            inCollection = inCollection,
            cookCount = cookCount,
            lastCookedAt = lastCookedAt,
        )
        return PlanCandidate(recipe, classifier.classify(recipe))
    }

    private val gekocht = (1..4).map { gericht("Bekannt $it", id = it.toLong(), cookCount = it) }
    private val gespeichert = (1..4).map { gericht("Gespeichert $it", id = 10L + it) }
    private val neu = (1..12).map { gericht("Neu $it") }
    private val alles = (neu + gespeichert + gekocht).shuffled(Random(3))

    private fun profil(choice: RecipeChoice, tage: Int, budget: Int = 400) = UserProfile(
        householdSize = 2,
        cookDays = Weekday.entries.take(tage).toSet(),
        mealSlots = setOf(MealSlot.ABEND),
        weeklyBudget = budget,
        recipeChoice = choice,
    )

    private fun PlanDraft.titel() = meals.map { it.recipe.title }

    private fun List<PlanCandidate>.titel() = map { it.recipe.title }.toSet()

    /** Der Zufall mischt mit - was gelten soll, muss bei jedem Wurf gelten. */
    private fun wuerfe(pruefe: (Random) -> Unit) = repeat(40) { pruefe(Random(it)) }

    @Test
    fun `haeufig gekocht nimmt nur Gekochtes, solange es reicht - das Haeufigste zuerst`() = wuerfe { zufall ->
        val plan = generator.generate(alles, profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 2), zufall)

        // Vier- und dreimal gekocht: Der Zufall entscheidet hoechstens zwischen Gleichen.
        assertEquals(setOf("Bekannt 4", "Bekannt 3"), plan.titel().toSet())
    }

    @Test
    fun `das Haeufigste kommt auch dann zuerst, wenn anderes besser zu Stimmung und Abwechslung passt`() =
        wuerfe { zufall ->
            // Dreimal etwas Langsames, oft gekocht. Dazu Schnelles, das genau zur Stimmung passt
            // und ein anderes Etikett traegt - aber erst einmal auf dem Tisch stand.
            val lieblinge = (1..3).map { gericht("Eintopf $it", id = it.toLong(), cookCount = 5, minuten = 90) }
            val schnell = (1..5).map { gericht("Salat $it", id = 20L + it, cookCount = 1, minuten = 5) }
            assertTrue(lieblinge.map { it.traits.label }.none { it in schnell.map { s -> s.traits.label } })
            val profil = profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 3).copy(moods = setOf(Mood.SCHNELL, Mood.LEICHT))

            val plan = generator.generate((schnell + lieblinge).shuffled(zufall), profil, zufall)

            assertEquals(lieblinge.titel(), plan.titel().toSet())
        }

    @Test
    fun `reicht das Gekochte nicht, fuellt erst Gespeichertes auf und zuletzt Neues`() = wuerfe { zufall ->
        val sechs = generator.generate(alles, profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 6), zufall).titel()
        assertTrue(sechs.containsAll(gekocht.titel()), "$sechs")
        assertEquals(2, sechs.count { it in gespeichert.titel() }, "$sechs")

        val wenigGespeichert = gekocht + gespeichert.take(1) + neu
        val aufgefuellt =
            generator.generate(wenigGespeichert, profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 7), zufall).titel()
        assertTrue(aufgefuellt.containsAll(gekocht.titel() + "Gespeichert 1"), "$aufgefuellt")
        assertEquals(2, aufgefuellt.count { it in neu.titel() }, "$aufgefuellt")
    }

    @Test
    fun `aufgefuellt wird abwechslungsreich - nicht mit dreimal derselben Art Gericht`() = wuerfe { zufall ->
        val schnell = (1..5).map { gericht("Salat $it", minuten = 5) }
        val eintopf = (1..3).map { gericht("Eintopf $it", minuten = 90) }
        val profil = profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 3).copy(moods = setOf(Mood.SCHNELL))

        val etiketten = generator.generate(schnell + eintopf, profil, zufall).meals.map { it.label }

        assertEquals(2, etiketten.toSet().size, "$etiketten")
    }

    @Test
    fun `meine Rezepte heisst meine Rezepte - gekocht oder nicht, aber nichts Neues`() = wuerfe { zufall ->
        val plan = generator.generate(alles, profil(RecipeChoice.GESPEICHERT, tage = 7), zufall).titel()

        assertEquals(7, plan.size)
        assertTrue(plan.none { it in neu.titel() }, "$plan")
    }

    @Test
    fun `nur Neues bringt weder Gespeichertes noch Gekochtes - auch nicht, wenn der Platz fehlt`() = wuerfe { zufall ->
        val schonGekocht = gericht("Einmal aus dem Netz")
        val bekannt = RecentlyCooked(
            RecentlyCooked.keysOf(schonGekocht.recipe).associateWith { heute - 40 * tag },
            now = heute,
        )

        val plan = generator
            .generate(
                gekocht + gespeichert + schonGekocht + neu.take(3),
                profil(RecipeChoice.NEU, tage = 7),
                zufall,
                cooked = bekannt,
            ).titel()

        // Drei neue Gerichte fuer sieben Tage: Dann sind es drei - und der Bildschirm sagt es.
        assertEquals(neu.take(3).titel(), plan.toSet())
    }

    @Test
    fun `ein Rezept, das nur fuer den Plan geholt wurde, gilt weiter als neu`() {
        val nurImPlan = gericht("Aus dem alten Plan", id = 99L, inCollection = false)

        assertEquals(0, RecipeChoice.NEU.tierOf(nurImPlan.recipe, RecentlyCooked.NONE))
        assertEquals(1, RecipeChoice.GESPEICHERT.tierOf(nurImPlan.recipe, RecentlyCooked.NONE))
    }

    @Test
    fun `wer haeufig Gekochtes will, bekommt es auch von letzter Woche - vor allem anderen`() = wuerfe { zufall ->
        val letzteWoche = gericht("Rösti", id = 50L, cookCount = 9, lastCookedAt = heute - 6 * tag)

        val plan = generator
            .generate(
                gespeichert + neu + letzteWoche,
                profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 1),
                zufall,
                cooked = RecentlyCooked(emptyMap(), now = heute),
            ).titel()

        assertEquals(listOf("Rösti"), plan)
    }

    @Test
    fun `innerhalb der Auswahl gilt die Abwechslung - von letzter Woche kommt zuletzt`() = wuerfe { zufall ->
        val letzteWoche = gericht("Rösti", id = 50L, cookCount = 9, lastCookedAt = heute - 6 * tag)

        val plan = generator
            .generate(
                gekocht + letzteWoche,
                profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 4),
                zufall,
                cooked = RecentlyCooked(emptyMap(), now = heute),
            ).titel()

        assertFalse("Rösti" in plan, "$plan")
    }

    @Test
    fun `auch ein knappes Budget macht aus meinen Rezepten keine fremden`() = wuerfe { zufall ->
        val teuer = (1..3).map { gericht("Filet $it", id = it.toLong(), zutat = "Rindsfilet", gramm = 800.0) }
        val billig = (1..6).map { gericht("Neu $it", gramm = 200.0) }

        val plan = generator.generate(teuer + billig, profil(RecipeChoice.GESPEICHERT, 3, budget = 20), zufall)

        assertTrue(plan.isOverBudget, "sonst prueft der Test nichts")
        assertEquals(teuer.titel(), plan.titel().toSet())
    }

    @Test
    fun `hat das teuerste Gericht keinen Ersatz, wird beim naechstteuren gespart`() = wuerfe { zufall ->
        // Beide gespeicherten Gerichte sind teuer und stehen fest - gespart werden kann nur beim Auffuellen.
        val eigene = (1..2).map { gericht("Rindsbraten $it", id = it.toLong(), zutat = "Rindfleisch", gramm = 2_000.0) }
        val teuer = (1..4).map { gericht("Lachs $it", zutat = "Lachs", gramm = 800.0) }
        val guenstig = (1..4).map { gericht("Kartoffelpfanne $it") }

        val plan = generator.generate(
            (eigene + teuer + guenstig).shuffled(zufall),
            profil(RecipeChoice.GESPEICHERT, tage = 5, budget = 60),
            zufall,
        )

        assertEquals(eigene.titel() + plan.titel().filter { it.startsWith("Kartoffel") }, plan.titel().toSet())
    }

    @Test
    fun `beim Tauschen gilt dieselbe Auswahl - erst wenn nichts mehr frei ist, kommt anderes`() = wuerfe { zufall ->
        val profil = profil(RecipeChoice.HAEUFIG_GEKOCHT, tage = 1)
        val plan = generator.generate(alles, profil, zufall)
        val platz = plan.meals.single().place

        val getauscht = generator.replace(plan, platz, alles, profil, random = zufall)
        assertTrue(getauscht.titel().single() in gekocht.titel() - plan.titel().toSet())

        val verworfen = gekocht.map { it.key }.toSet()
        val danach = generator.replace(plan, platz, alles, profil, avoid = verworfen, random = zufall)
        assertTrue(danach.titel().single() in gespeichert.titel())
    }

    @Test
    fun `gemischt bevorzugt niemanden`() {
        val herkunft = (0 until 60).flatMap { wurf ->
            generator
                .generate(alles, profil(RecipeChoice.GEMISCHT, tage = 5), Random(wurf))
                .titel()
                .map { it.substringBefore(' ') }
        }

        assertEquals(setOf("Bekannt", "Gespeichert", "Neu"), herkunft.toSet())
    }
}
