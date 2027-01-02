package ch.rezeptli.app.presentation.multiplayer

import androidx.lifecycle.viewModelScope
import ch.rezeptli.app.domain.deck.CuratedDeckBuilder
import ch.rezeptli.app.domain.deck.DeckEntry
import ch.rezeptli.app.domain.deck.DeckTitles
import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.model.RecipeFilter
import ch.rezeptli.app.domain.model.WebRecipe
import ch.rezeptli.app.domain.multiplayer.ActiveRound
import ch.rezeptli.app.domain.multiplayer.PairingError
import ch.rezeptli.app.domain.multiplayer.RoundEnd
import ch.rezeptli.app.domain.multiplayer.RoundKeys
import ch.rezeptli.app.domain.multiplayer.RoundOffer
import ch.rezeptli.app.domain.multiplayer.RoundPhase
import ch.rezeptli.app.domain.multiplayer.RoundSource
import ch.rezeptli.app.domain.multiplayer.SharedContent
import ch.rezeptli.app.domain.multiplayer.SharedIngredient
import ch.rezeptli.app.domain.multiplayer.SharedRecipe
import ch.rezeptli.app.domain.multiplayer.SharedSelectionHolder
import ch.rezeptli.app.domain.multiplayer.SharedVote
import ch.rezeptli.app.domain.parser.IngredientTextParser
import ch.rezeptli.app.domain.plan.AddToPlanUseCase
import ch.rezeptli.app.domain.plan.CheckRecipeCardUseCase
import ch.rezeptli.app.domain.plan.CourseChoice
import ch.rezeptli.app.domain.plan.DietaryFilter
import ch.rezeptli.app.domain.plan.MealLabel
import ch.rezeptli.app.domain.plan.OverwritePlanUseCase
import ch.rezeptli.app.domain.plan.PlanGenerator
import ch.rezeptli.app.domain.plan.PlanPersister
import ch.rezeptli.app.domain.plan.PlanPlace
import ch.rezeptli.app.domain.plan.PlanWrite
import ch.rezeptli.app.domain.plan.ReadRecipeCardUseCase
import ch.rezeptli.app.domain.plan.RecipeClassifier
import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.profile.Diet
import ch.rezeptli.app.domain.profile.Dislike
import ch.rezeptli.app.domain.profile.Intolerance
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.ranking.SourceOrigin
import ch.rezeptli.app.domain.repository.DeckPool
import ch.rezeptli.app.domain.shopping.ShoppingListAggregator
import ch.rezeptli.app.domain.steps.InstructionSplitter
import ch.rezeptli.app.domain.translate.NoTranslation
import ch.rezeptli.app.domain.usecase.AddRecipesToShoppingListUseCase
import ch.rezeptli.app.domain.usecase.BuildRoundContributionUseCase
import ch.rezeptli.app.domain.usecase.BuildSwipeDeckUseCase
import ch.rezeptli.app.domain.usecase.FetchMatchesUseCase
import ch.rezeptli.app.domain.usecase.KeepMatchesUseCase
import ch.rezeptli.app.domain.usecase.LoadWebRecipeUseCase
import ch.rezeptli.app.domain.usecase.ObserveRoundUseCase
import ch.rezeptli.app.domain.usecase.SaveRecipeUseCase
import ch.rezeptli.app.domain.usecase.ShareOwnMatchesUseCase
import ch.rezeptli.app.fake.FakeActiveRoundRepository
import ch.rezeptli.app.fake.FakePairingRepository
import ch.rezeptli.app.fake.FakePairingRepository.Companion.CODE
import ch.rezeptli.app.fake.FakePlanRepository
import ch.rezeptli.app.fake.FakeRecipeRepository
import ch.rezeptli.app.fake.FakeShoppingListRepository
import ch.rezeptli.app.fake.FakeUserProfileRepository
import ch.rezeptli.app.fake.FakeWebRecipeRepository
import ch.rezeptli.app.fake.adjustPlanFor
import ch.rezeptli.app.util.MainDispatcherExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Die gemeinsame Runde aus der Sicht eines Telefons. Die zweite Person spielt der Test
 * selbst, ueber [FakePairingRepository].
 *
 * Jeder Abschnitt gehoert zu einer Beobachtung vom Geraet: der Code soll zuerst stehen, nur
 * wer eroeffnet hat, legt die Anzahl fest, "das will ich nicht" gilt fuer beide, beide
 * sehen dieselbe erste Karte, beim Ziel ist Schluss, und ist der Stapel durch, wird gefragt.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MultiplayerViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val pairing = FakePairingRepository()
    private val activeRounds = FakeActiveRoundRepository()
    private val selectionHolder = SharedSelectionHolder()
    private val shoppingRepository = FakeShoppingListRepository()
    private val planRepository = FakePlanRepository()

    // ------------------------------------------------------------------ die eigene Sammlung

    private fun rezept(id: Long, titel: String, vararg zutaten: String, url: String? = "https://a.example/rezept-$id") =
        Recipe(
            id = id,
            title = titel,
            instructions = "In der Pfanne anbraten.",
            ingredients = zutaten.map { Ingredient(name = it) },
            servings = 4,
            photoUri = url?.let { "$it.jpg" } ?: "content://media/foto-$id",
            sourceUrl = url,
            sourceName = url?.let { "Quelle A" },
        )

    private val roesti = rezept(1L, "Rösti", "Kartoffeln", "Bratbutter")
    private val lachs = rezept(2L, "Lachs mit Reis", "Lachsfilet", "Reis")
    private val tofu = rezept(3L, "Tofu-Geschnetzeltes", "Tofu", "Sojasauce", "Reis")
    private val gratin = rezept(4L, "Omas Gratin", "Kartoffeln", "Rahm", url = null)
    private val smoothie = rezept(5L, "Erdbeer-Smoothie", "Erdbeeren", "Joghurt")

    // Wie die echte Datenbank raeumt der Ersatz weg, was nur fuer den Plan geholt wurde und dort
    // nicht mehr steht - dafuer muss er den Plan kennen.
    private val sammlung =
        FakeRecipeRepository(listOf(roesti, lachs, tofu, gratin, smoothie)).also { it.plan = planRepository }

    // ------------------------------------------------------------------ das Rezeptverzeichnis

    private fun eintrag(titel: String): DeckEntry {
        val name = titel.lowercase().replace(' ', '-')
        return DeckEntry(
            url = "https://neu.example/$name",
            title = titel,
            imageUrl = "https://neu.example/$name.jpg",
            sourceId = "neu",
            sourceName = "Neue Quelle",
        )
    }

    private val neuePasta = eintrag("Pasta Pesto")
    private val neuerFisch = eintrag("Forelle blau")
    private val neueSuppe = eintrag("Linsensuppe")
    private val neuerDrink = eintrag("Mojito")

    private fun seite(eintrag: DeckEntry, vararg zutaten: String) = eintrag.url to WebRecipe(
        title = eintrag.title,
        ingredientLines = zutaten.toList(),
        instructions = "Kochen.",
        imageUrl = eintrag.imageUrl,
        totalMinutes = 25,
        servings = "4",
        sourceUrl = eintrag.url,
        sourceName = eintrag.sourceName,
    )

    private val risottoUrl = "https://b.example/risotto"

    private val web = FakeWebRecipeRepository(
        pool = DeckPool(
            entriesBySource = mapOf("neu" to listOf(neuePasta, neuerFisch, neueSuppe, neuerDrink)),
            origins = mapOf("neu" to SourceOrigin("neu", Country.SCHWEIZ)),
        ),
        recipeByUrl = mapOf(
            seite(neuePasta, "400 g Spaghetti", "1 Bund Basilikum"),
            seite(neuerFisch, "2 Forellen", "1 Zitrone"),
            seite(neueSuppe, "300 g Linsen", "2 Karotten"),
            risottoUrl to WebRecipe(
                title = "Risotto",
                ingredientLines = listOf("300 g Risottoreis", "1 l Bouillon"),
                instructions = "Rühren.",
                servings = "4",
                sourceUrl = risottoUrl,
                sourceName = "Quelle B",
            ),
        ),
    )

    // ------------------------------------------------------------------ was die andere Person mitbringt

    private val risotto = RoundOffer(
        key = RoundKeys.forUrl(risottoUrl),
        title = "Risotto",
        sourceUrl = risottoUrl,
        imageUrl = "$risottoUrl.jpg",
    )
    private val eintopf = RoundOffer(key = RoundKeys.forTitle("Beats Eintopf"), title = "Beats Eintopf")

    /** Dasselbe Rezept, das auch in der eigenen Sammlung liegt - nur von der anderen Person beigesteuert. */
    private val ihreRoesti =
        RoundOffer(key = RoundKeys.forUrl(roesti.sourceUrl!!), title = "Rösti", sourceUrl = roesti.sourceUrl)

    private fun createViewModel(
        profile: UserProfile = UserProfile(country = Country.SCHWEIZ),
        recipes: FakeRecipeRepository = sammlung,
        profileRepository: FakeUserProfileRepository = FakeUserProfileRepository(profile),
    ): MultiplayerViewModel {
        val readCard = ReadRecipeCardUseCase(web, IngredientTextParser(), RecipeClassifier())
        val checkCard = CheckRecipeCardUseCase(readCard)
        val loadWebRecipe = LoadWebRecipeUseCase(web, IngredientTextParser(), InstructionSplitter(), NoTranslation)
        val saveRecipe = SaveRecipeUseCase(recipes, InstructionSplitter(), adjustPlanFor(recipes))
        val generator = PlanGenerator(ShoppingListAggregator())
        return MultiplayerViewModel(
            pairing = pairing,
            observeRound = ObserveRoundUseCase(pairing),
            buildContribution = BuildRoundContributionUseCase(
                recipeRepository = recipes,
                classifier = RecipeClassifier(),
                buildDeck = BuildSwipeDeckUseCase(
                    webRepository = web,
                    profileRepository = profileRepository,
                    builder = CuratedDeckBuilder(),
                    titles = DeckTitles(RecipeClassifier()),
                    dispatcher = mainDispatcher.testDispatcher,
                ),
                checkCard = checkCard,
                dispatcher = mainDispatcher.testDispatcher,
            ),
            selectionHolder = selectionHolder,
            activeRounds = activeRounds,
            profileRepository = profileRepository,
            recipeRepository = recipes,
            readCard = readCard,
            fetchMatches = FetchMatchesUseCase(pairing, recipes, loadWebRecipe),
            keepMatches = KeepMatchesUseCase(recipes, saveRecipe),
            shareOwnMatches = ShareOwnMatchesUseCase(pairing, recipes),
            addToShoppingList = AddRecipesToShoppingListUseCase(recipes, shoppingRepository, ShoppingListAggregator()),
            addToPlan = AddToPlanUseCase(
                profileRepository = profileRepository,
                planRepository = planRepository,
                recipeRepository = recipes,
                classifier = RecipeClassifier(),
                generator = generator,
                persister = PlanPersister(recipes, planRepository, Dispatchers.Unconfined),
            ),
            overwritePlan = OverwritePlanUseCase(
                profileRepository = profileRepository,
                planRepository = planRepository,
                recipeRepository = recipes,
                classifier = RecipeClassifier(),
                generator = generator,
                persister = PlanPersister(recipes, planRepository, Dispatchers.Unconfined),
            ),
        )
    }

    /**
     * Stellt ein ViewModel bereit und beendet danach sein Nachfragen beim Dienst.
     *
     * Das ViewModel fragt den Stand der Runde wiederholt ab. `runTest` wartet am Ende darauf,
     * dass nichts mehr geplant ist - ohne das Aufraeumen hier (und zwar *im* Testrumpf, ein
     * `@AfterEach` kaeme zu spaet) liefe der Test ewig.
     */
    private suspend fun TestScope.mitViewModel(
        viewModel: MultiplayerViewModel = createViewModel(),
        block: suspend TestScope.(MultiplayerViewModel) -> Unit,
    ) {
        try {
            block(viewModel)
        } finally {
            viewModel.onLeave()
            advanceUntilIdle()
        }
    }

    /** Laesst die Zeit bis zum naechsten Nachfragen beim Dienst vergehen. */
    private fun TestScope.nachfragen() {
        advanceTimeBy(POLL_MS)
        runCurrent()
    }

    private val MultiplayerViewModel.state get() = uiState.value

    private fun MultiplayerViewModel.offeneTitel() = state.remainingCards.map { it.title }

    private fun MultiplayerViewModel.kennung(titel: String) = state.stack.first { it.title == titel }.recipeId

    /** Ich eroeffne, die andere Person tritt bei. */
    private fun TestScope.lobbyAlsGastgeber(
        viewModel: MultiplayerViewModel,
        ihreAngaben: DietaryFilter = DietaryFilter(),
    ) {
        viewModel.onHost()
        pairing.partnerJoins(ihreAngaben)
        nachfragen()
    }

    /** Die andere Person hat eroeffnet, ich trete bei. */
    private fun beitreten(viewModel: MultiplayerViewModel, ihreAngaben: DietaryFilter = DietaryFilter()) {
        pairing.partnerHosts(ihreAngaben)
        viewModel.onCodeInputChange(CODE)
        viewModel.onJoin()
    }

    /** Bringt die Runde bis zum gemeinsamen Stapel aus den gespeicherten Rezepten beider. */
    private fun TestScope.bisZumStapel(
        viewModel: MultiplayerViewModel,
        ziel: Int = 3,
        vararg ihreKarten: RoundOffer = arrayOf(risotto, eintopf),
    ) {
        lobbyAlsGastgeber(viewModel)
        viewModel.onTargetChange(ziel)
        viewModel.onStart()
        pairing.partnerContributes(*ihreKarten)
        nachfragen()
    }

    // ------------------------------------------------------------------ Lobby: der Code zuerst

    @Test
    fun `eroeffnen liefert sofort den Code - noch bevor irgendetwas festgelegt ist`() = runTest {
        mitViewModel { viewModel ->
            viewModel.onHost()

            assertEquals(MultiplayerStep.LOBBY, viewModel.state.step)
            assertEquals(CODE, viewModel.state.code)
            assertTrue(viewModel.state.isHost)
            assertTrue(viewModel.state.isAlone)
            // Es ist noch kein einziges Rezept beim Dienst - der Code allein genuegt zum Einladen.
            assertTrue(pairing.myContributions.isEmpty())
            assertEquals(
                ActiveRound(
                    code = CODE,
                    isHost = true,
                    expiresAt = FakePairingRepository.EXPIRY,
                    savedWishes = DietaryFilter().fingerprint,
                ),
                activeRounds.round,
            )
        }
    }

    @Test
    fun `wer eroeffnet hat, legt Anzahl, Art und Quelle fest`() = runTest {
        mitViewModel { viewModel ->
            viewModel.onHost()

            viewModel.onTargetChange(5)
            viewModel.onCourseChange(CourseChoice.BEIDES)
            viewModel.onSourceChange(RoundSource.NEU)

            assertEquals(5, pairing.target)
            assertEquals(CourseChoice.BEIDES, pairing.course)
            assertEquals(RoundSource.NEU, pairing.source)
            assertEquals(5, viewModel.state.target)
            assertEquals(CourseChoice.BEIDES, viewModel.state.course)
            assertEquals(RoundSource.NEU, viewModel.state.source)
        }
    }

    @Test
    fun `die eingeladene Person kann die Anzahl nicht aendern - sie sieht aber, was festgelegt wird`() = runTest {
        mitViewModel { viewModel ->
            beitreten(viewModel)
            assertEquals(MultiplayerStep.LOBBY, viewModel.state.step)
            assertFalse(viewModel.state.isHost)

            viewModel.onTargetChange(7)
            viewModel.onCourseChange(CourseChoice.GETRAENKE)
            viewModel.onStart()

            assertEquals(3, pairing.target)
            assertEquals(3, viewModel.state.target)
            assertEquals(RoundPhase.LOBBY, pairing.phase)

            pairing.partnerConfigures(target = 2, course = CourseChoice.BEIDES, source = RoundSource.NEU)
            nachfragen()

            assertEquals(2, viewModel.state.target)
            assertEquals(CourseChoice.BEIDES, viewModel.state.course)
            assertEquals(RoundSource.NEU, viewModel.state.source)
        }
    }

    @Test
    fun `eine Einstellung, die am Netz scheitert, kommt nach - sonst suchen beide verschieden viel`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            pairing.failNextSettings = 1

            viewModel.onTargetChange(7)

            assertEquals(7, viewModel.state.target)
            assertEquals(3, pairing.target, "noch weiss der Dienst nichts davon")

            nachfragen()

            assertEquals(7, pairing.target)
            assertEquals(7, viewModel.state.target)
        }
    }

    @Test
    fun `wer gleich nach dem Einstellen startet, startet mit dem, was auf dem Bildschirm steht`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            pairing.failNextSettings = 2
            viewModel.onTargetChange(5)
            viewModel.onCourseChange(CourseChoice.BEIDES)

            viewModel.onStart()

            assertEquals(MultiplayerStep.SAMMELN, viewModel.state.step)
            assertEquals(5, pairing.target)
            assertEquals(CourseChoice.BEIDES, pairing.course)
        }
    }

    @Test
    fun `starten laesst sich erst, wenn die zweite Person da ist`() = runTest {
        mitViewModel { viewModel ->
            viewModel.onHost()

            viewModel.onStart()
            assertEquals(RoundPhase.LOBBY, pairing.phase)

            pairing.partnerJoins()
            nachfragen()
            assertFalse(viewModel.state.isAlone)

            viewModel.onStart()
            assertEquals(RoundPhase.SAMMELN, pairing.phase)
            assertEquals(MultiplayerStep.SAMMELN, viewModel.state.step)
        }
    }

    // ------------------------------------------------------------------ was nicht auf den Tisch darf

    @Test
    fun `was eine Person nicht will, gilt fuer beide`() = runTest {
        // Der Fall vom Geraet: Mir ist vegan recht, mein Gegenueber will es nicht. Frueher
        // sah ich die veganen Karten trotzdem.
        val ich = UserProfile(country = Country.SCHWEIZ, dislikes = setOf(Dislike.FISCH))
        mitViewModel(createViewModel(profile = ich)) { viewModel ->
            lobbyAlsGastgeber(viewModel, ihreAngaben = DietaryFilter(dislikes = setOf(Dislike.VEGAN)))

            assertEquals(setOf(Dislike.FISCH, Dislike.VEGAN), viewModel.state.restrictions.dislikes)

            viewModel.onStart()

            // Mein Beitrag enthaelt weder den Lachs (das will ich nicht) noch das Tofu-Gericht
            // (das will mein Gegenueber nicht) - und kein Getraenk, gesucht ist Essen.
            assertEquals(
                setOf("Rösti", "Omas Gratin"),
                pairing.myContributions
                    .getValue(0)
                    .map { it.title }
                    .toSet(),
            )
        }
    }

    @Test
    fun `die eigenen Angaben kommen aus den Vorlieben und gehen beim Eroeffnen mit`() = runTest {
        val ich = UserProfile(
            diets = setOf(Diet.PESCETARISCH),
            intolerances = setOf(Intolerance.NUESSE),
            dislikes = setOf(Dislike.PILZE),
            customDislikes = listOf("Rosinen"),
        )
        mitViewModel(createViewModel(profile = ich)) { viewModel ->
            assertEquals(DietaryFilter.of(ich), viewModel.state.ownRestrictions)

            viewModel.onHost()

            assertEquals(DietaryFilter.of(ich), pairing.restrictions)
        }
    }

    @Test
    fun `fuer die Runde lassen sich die eigenen Angaben aendern, ohne die Vorlieben anzufassen`() = runTest {
        val profil = FakeUserProfileRepository(UserProfile(dislikes = setOf(Dislike.FISCH)))
        mitViewModel(createViewModel(profileRepository = profil)) { viewModel ->
            viewModel.onOwnDislikeToggle(Dislike.FISCH)
            viewModel.onOwnDislikeToggle(Dislike.PILZE)
            viewModel.onOwnMainDiet(Diet.VEGETARISCH)
            viewModel.onOwnIntoleranceToggle(Intolerance.GLUTEN)
            viewModel.onOwnCustomDislikeAdd("Rosinen")

            viewModel.onHost()

            assertEquals(
                DietaryFilter(
                    diets = setOf(Diet.VEGETARISCH),
                    intolerances = setOf(Intolerance.GLUTEN),
                    dislikes = setOf(Dislike.PILZE),
                    customDislikes = listOf("Rosinen"),
                ),
                pairing.restrictions,
            )
            // Die Vorlieben selbst sind unveraendert - die Aenderung galt nur dieser Runde.
            assertEquals(UserProfile(dislikes = setOf(Dislike.FISCH)), profil.current)
        }
    }

    @Test
    fun `Vorlieben, die sich bei offenem Bildschirm aendern, gelten fuer die naechste Runde`() = runTest {
        // Gemeldet: Pilzgerichte trotz "keine Pilze". Dieser Bildschirm bleibt liegen, wenn man
        // zum Tab "Vorlieben" wechselt - und eroeffnete danach mit dem Stand von vorher.
        val profil = FakeUserProfileRepository(UserProfile(dislikes = setOf(Dislike.FISCH)))
        mitViewModel(createViewModel(profileRepository = profil)) { viewModel ->
            assertEquals(setOf(Dislike.FISCH), viewModel.state.ownRestrictions.dislikes)

            profil.update { it.copy(dislikes = it.dislikes + Dislike.PILZE, customDislikes = listOf("Rosinen")) }

            assertEquals(setOf(Dislike.FISCH, Dislike.PILZE), viewModel.state.ownRestrictions.dislikes)

            viewModel.onHost()

            assertEquals(setOf(Dislike.FISCH, Dislike.PILZE), pairing.restrictions.dislikes)
            assertEquals(listOf("Rosinen"), pairing.restrictions.customDislikes)
        }
    }

    @Test
    fun `nur Getraenke heisst - der eigene Beitrag besteht nur aus Getraenken`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            viewModel.onCourseChange(CourseChoice.GETRAENKE)

            viewModel.onStart()

            assertEquals(listOf("Erdbeer-Smoothie"), pairing.myContributions.getValue(0).map { it.title })
        }
    }

    // ------------------------------------------------------------------ der gemeinsame Stapel

    @Test
    fun `der Stapel entsteht aus den gespeicherten Rezepten beider`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            viewModel.onStart()

            // Mein Teil ist abgegeben; es fehlt noch der der anderen Person.
            assertEquals(MultiplayerStep.SAMMELN, viewModel.state.step)
            assertTrue(viewModel.state.hasContributed)
            assertEquals(4, pairing.myContributions.getValue(0).size)

            pairing.partnerContributes(risotto, eintopf)
            nachfragen()

            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
            assertEquals(6, viewModel.state.stack.size)
            assertTrue("Risotto" in viewModel.offeneTitel())
            assertTrue("Rösti" in viewModel.offeneTitel())
        }
    }

    @Test
    fun `ein eigenes Foto und eine eigene Rezeptnummer verlassen das Telefon nicht als Bild oder Adresse`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            viewModel.onStart()

            val meinGratin = pairing.myContributions.getValue(0).first { it.title == "Omas Gratin" }
            // Ein Dateipfad vom eigenen Telefon nuetzt dem anderen nichts.
            assertNull(meinGratin.imageUrl)
            assertNull(meinGratin.sourceUrl)
            // Wiedererkannt wird es am Titel - eine Nummer vom eigenen Telefon steckt nicht darin.
            assertEquals(RoundKeys.forTitle("Omas Gratin"), meinGratin.key)

            val meineRoesti = pairing.myContributions.getValue(0).first { it.title == "Rösti" }
            assertEquals(roesti.sourceUrl, meineRoesti.sourceUrl)
            assertEquals("${roesti.sourceUrl}.jpg", meineRoesti.imageUrl)
        }
    }

    @Test
    fun `beide sehen denselben Stapel ab der ersten Karte - nichts wird still uebersprungen`() = runTest {
        // Auf dem Geraet stand ich bei Karte 0 und mein Gegenueber bei Karte 1: Jedes Telefon
        // hatte fuer sich aussortiert und dabei still "nein" gestimmt.
        val ich = UserProfile(country = Country.SCHWEIZ, dislikes = setOf(Dislike.FISCH))
        mitViewModel(createViewModel(profile = ich)) { viewModel ->
            bisZumStapel(viewModel)

            assertEquals(pairing.stack.map { it.title }, viewModel.offeneTitel())
            assertEquals(
                pairing.stack.first().title,
                viewModel.state.remainingCards
                    .first()
                    .title,
            )
            assertTrue(pairing.receivedVotes.isEmpty(), "Vor dem ersten Wisch darf keine Stimme abgegeben sein")
            assertTrue(viewModel.state.decided.isEmpty())
        }
    }

    @Test
    fun `ein Rezept, das beide gespeichert haben, liegt nur einmal im Stapel`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ihreKarten = arrayOf(ihreRoesti, risotto))

            assertEquals(1, viewModel.state.stack.count { it.title == "Rösti" })
        }
    }

    @Test
    fun `der Stapel kommt einmal - nicht bei jedem Nachfragen wieder`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            val gesendet = pairing.stacksSent

            pairing.partnerVotes(viewModel.kennung("Risotto"), liked = true)
            nachfragen()
            pairing.partnerVotes(viewModel.kennung("Rösti"), liked = false)
            nachfragen()
            nachfragen()

            assertEquals(gesendet, pairing.stacksSent)
            assertEquals(6, viewModel.state.stack.size)
        }
    }

    // ------------------------------------------------------------------ wischen, Treffer, Schluss

    @Test
    fun `jede Entscheidung geht sofort an den Dienst`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            val erste = viewModel.state.remainingCards.first()

            viewModel.onSwiped(erste.id, liked = true)

            assertEquals(listOf(SharedVote(erste.id, true)), pairing.receivedVotes)
            assertFalse(erste.title in viewModel.offeneTitel())
            assertTrue(viewModel.state.canUndo)
        }
    }

    @Test
    fun `sobald die gewuenschte Anzahl gefunden ist, endet die Runde - auch mit offenen Karten`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val risottoKarte = viewModel.kennung("Risotto")

            viewModel.onSwiped(risottoKarte, liked = true)
            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)

            pairing.partnerVotes(risottoKarte, liked = true)
            nachfragen()

            // Fuenf Karten sind noch offen - niemand muss sie mehr durchwischen.
            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(RoundEnd.ZIEL, viewModel.state.end)
            assertEquals(listOf("Risotto"), viewModel.state.matches.map { it.title })
            // Gemerkt bleibt die Runde, bis jemand die Treffer verlaesst.
            assertEquals(CODE, activeRounds.round?.code)
            viewModel.onLeave()
            assertNull(activeRounds.round)
        }
    }

    @Test
    fun `wird die App nach dem Ende geschlossen, sind die Treffer beim naechsten Mal noch da`() = runTest {
        val erstes = createViewModel()
        bisZumStapel(erstes, ziel = 1)
        val risottoKarte = erstes.kennung("Risotto")
        erstes.onSwiped(risottoKarte, liked = true)
        pairing.partnerVotes(risottoKarte, liked = true)
        nachfragen()
        assertEquals(MultiplayerStep.TREFFER, erstes.state.step)
        erstes.viewModelScope.cancel()

        mitViewModel(createViewModel()) { viewModel ->
            assertEquals(CODE, viewModel.state.resumableCode)

            viewModel.onResume()

            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(listOf("Risotto"), viewModel.state.matches.map { it.title })
        }
    }

    @Test
    fun `eine fertige Runde wird nicht weiter abgefragt - auch nicht nach dem Fortsetzen`() = runTest {
        val erstes = createViewModel()
        bisZumStapel(erstes)
        erstes.onLeave()
        pairing.partnerEnds()

        mitViewModel(createViewModel()) { viewModel ->
            viewModel.onResume()
            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            val bisher = pairing.stateRequests

            advanceTimeBy(60_000L)
            runCurrent()

            assertEquals(bisher, pairing.stateRequests, "an einer fertigen Runde aendert sich nichts mehr")
        }
    }

    @Test
    fun `bringt der eigene Wisch den letzten Treffer, ist sofort Schluss`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val risottoKarte = viewModel.kennung("Risotto")
            pairing.partnerVotes(risottoKarte, liked = true)

            viewModel.onSwiped(risottoKarte, liked = true)

            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(1, viewModel.state.matchCount)
        }
    }

    @Test
    fun `der Zaehler zeigt gemeinsame Treffer - eine Zustimmung allein zaehlt nicht`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            val risottoKarte = viewModel.kennung("Risotto")

            viewModel.onSwiped(risottoKarte, liked = true)
            assertEquals(0, viewModel.state.matchCount)

            pairing.partnerVotes(risottoKarte, liked = true)
            nachfragen()

            assertEquals(1, viewModel.state.matchCount)
            assertEquals(3, viewModel.state.target)
            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
        }
    }

    @Test
    fun `wer den Stapel durch hat, wartet - die Runde laeuft fuer die andere Person weiter`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)

            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = false) }

            assertEquals(MultiplayerStep.WARTET, viewModel.state.step)
            assertEquals(RoundPhase.LAEUFT, pairing.phase)
            assertEquals(6, pairing.receivedVotes.size)
        }
    }

    // ------------------------------------------------------------------ der Stapel ist durch

    @Test
    fun `sind die gespeicherten Rezepte durch und das Ziel nicht erreicht, wird gefragt`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            val risottoKarte = viewModel.kennung("Risotto")

            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = it.id == risottoKarte) }
            pairing.partnerVotesAll { it.recipeId == risottoKarte }
            nachfragen()

            assertEquals(MultiplayerStep.FRAGE, viewModel.state.step)
            assertEquals(1, viewModel.state.matchCount)
            assertEquals(listOf("Risotto"), viewModel.state.matches.map { it.title })
            assertEquals(RoundSource.GESPEICHERT, viewModel.state.source)
        }
    }

    @Test
    fun `weitermachen bringt einen neuen Stapel aus neuen Rezepten`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = false) }
            pairing.partnerVotesAll { false }
            nachfragen()

            viewModel.onContinue()

            // Mein Beitrag zur neuen Runde kommt aus dem Verzeichnis - ohne Getraenke, gesucht ist Essen.
            assertEquals(RoundSource.NEU, pairing.source)
            assertEquals(
                setOf("Pasta Pesto", "Forelle blau", "Linsensuppe"),
                pairing.myContributions
                    .getValue(1)
                    .map { it.title }
                    .toSet(),
            )

            pairing.partnerContributes(
                RoundOffer(key = "u-neu", title = "Shakshuka", sourceUrl = "https://b.example/shakshuka"),
            )
            nachfragen()

            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
            assertEquals(
                setOf("Pasta Pesto", "Forelle blau", "Linsensuppe", "Shakshuka"),
                viewModel.offeneTitel().toSet(),
            )
            // Die neue Runde beginnt ohne Vorgeschichte.
            assertTrue(viewModel.state.decided.isEmpty())
            assertFalse(viewModel.state.canUndo)
        }
    }

    @Test
    fun `neue Rezepte werden an ihrer Seite geprueft, wenn jemand etwas ausgeschlossen hat`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel, ihreAngaben = DietaryFilter(dislikes = setOf(Dislike.FISCH)))
            viewModel.onSourceChange(RoundSource.NEU)

            viewModel.onStart()

            // "Forelle blau" verraet sich schon im Titel; alles andere wurde gelesen und passt.
            assertEquals(
                setOf("Pasta Pesto", "Linsensuppe"),
                pairing.myContributions
                    .getValue(0)
                    .map { it.title }
                    .toSet(),
            )
        }
    }

    @Test
    fun `nur wer eroeffnet hat, entscheidet, ob es weitergeht`() = runTest {
        mitViewModel { viewModel ->
            beitreten(viewModel)
            pairing.partnerStarts()
            nachfragen()
            pairing.partnerContributes(risotto)
            nachfragen()
            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = false) }
            pairing.partnerVotesAll { false }
            nachfragen()
            assertEquals(MultiplayerStep.FRAGE, viewModel.state.step)

            viewModel.onContinue()
            assertEquals(RoundPhase.FRAGE, pairing.phase)

            pairing.partnerContinues()
            nachfragen()
            assertEquals(1, pairing.round)
            assertTrue(
                1 in pairing.myContributions,
                "Sobald es weitergeht, steuert auch dieses Telefon neue Karten bei",
            )
        }
    }

    @Test
    fun `aufhoeren behaelt, was bis dahin gefunden wurde`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            val risottoKarte = viewModel.kennung("Risotto")
            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = it.id == risottoKarte) }
            pairing.partnerVotesAll { it.recipeId == risottoKarte }
            nachfragen()

            viewModel.onEndRound()

            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(RoundEnd.GASTGEBER, viewModel.state.end)
            assertEquals(listOf("Risotto"), viewModel.state.matches.map { it.title })
        }
    }

    @Test
    fun `hat niemand ein passendes gespeichertes Rezept, geht es ohne Rueckfrage mit neuen weiter`() = runTest {
        mitViewModel(createViewModel(recipes = FakeRecipeRepository())) { viewModel ->
            lobbyAlsGastgeber(viewModel)
            viewModel.onStart()
            assertTrue(pairing.myContributions.getValue(0).isEmpty())

            pairing.partnerContributes()
            nachfragen()

            assertEquals(1, pairing.round)
            assertEquals(RoundSource.NEU, pairing.source)
            assertEquals(3, pairing.myContributions.getValue(1).size)
        }
    }

    @Test
    fun `beendet die andere Person die Runde, erfaehrt man es und behaelt die Treffer`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            val risottoKarte = viewModel.kennung("Risotto")
            viewModel.onSwiped(risottoKarte, liked = true)
            pairing.partnerVotes(risottoKarte, liked = true)

            pairing.partnerEnds()
            nachfragen()

            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(RoundEnd.VERLASSEN, viewModel.state.end)
            assertEquals(listOf("Risotto"), viewModel.state.matches.map { it.title })
        }
    }

    // ------------------------------------------------------------------ zuruecknehmen

    @Test
    fun `die letzte Entscheidung laesst sich zuruecknehmen - auf dem Telefon und beim Dienst`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            val (erste, zweite) = viewModel.state.remainingCards

            viewModel.onSwiped(erste.id, liked = true)
            viewModel.onSwiped(zweite.id, liked = false)
            viewModel.onUndo()

            assertEquals(
                zweite.title,
                viewModel.state.remainingCards
                    .first()
                    .title,
            )
            assertEquals(SharedVote(zweite.id, null), pairing.receivedVotes.last())
            assertTrue(viewModel.state.canUndo)

            viewModel.onUndo()
            assertEquals(
                erste.title,
                viewModel.state.remainingCards
                    .first()
                    .title,
            )
            assertFalse(viewModel.state.canUndo)
            assertTrue(viewModel.state.decided.isEmpty())
        }
    }

    @Test
    fun `mit der zurueckgenommenen Zustimmung verschwindet auch der Treffer`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            val risottoKarte = viewModel.kennung("Risotto")
            pairing.partnerVotes(risottoKarte, liked = true)

            viewModel.onSwiped(risottoKarte, liked = true)
            assertEquals(1, viewModel.state.matchCount)

            viewModel.onUndo()

            assertEquals(0, viewModel.state.matchCount)
            assertTrue(pairing.matches.isEmpty())
        }
    }

    @Test
    fun `auch nach der letzten Karte laesst sich noch ein Versehen zuruecknehmen`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            val karten = viewModel.state.remainingCards
            karten.forEach { viewModel.onSwiped(it.id, liked = false) }
            assertEquals(MultiplayerStep.WARTET, viewModel.state.step)

            viewModel.onUndo()

            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
            assertEquals(listOf(karten.last().title), viewModel.offeneTitel())
        }
    }

    // ------------------------------------------------------------------ Netz, Unterbruch, Verlust

    @Test
    fun `ohne Netz bleibt eine Entscheidung in der Warteschlange und wird nachgereicht`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            val (erste, zweite) = viewModel.state.remainingCards

            pairing.failWith = PairingError.NO_CONNECTION
            viewModel.onSwiped(erste.id, liked = true)
            viewModel.onSwiped(zweite.id, liked = false)

            // Die Karten sind weg, die Runde laeuft weiter - nur weiss der Dienst noch nichts davon.
            assertTrue(viewModel.state.isOffline)
            assertTrue(pairing.receivedVotes.isEmpty())
            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
            assertEquals(4, viewModel.state.remainingCards.size)

            pairing.failWith = null
            nachfragen()

            assertEquals(listOf(SharedVote(erste.id, true), SharedVote(zweite.id, false)), pairing.receivedVotes)
            assertFalse(viewModel.state.isOffline)
        }
    }

    @Test
    fun `nach einem langen Funkloch kommen alle Entscheidungen an - auch mehr, als in eine Anfrage passen`() = runTest {
        // Seit die ganze Sammlung im Stapel liegt, kann er hunderte Karten haben. Der Dienst
        // liest je Anfrage hoechstens 200 Stimmen; was darueber lag, ging frueher verloren.
        val grosseSammlung = (1..260).map { nummer ->
            RoundOffer(key = "t:gericht-$nummer", title = "Gericht $nummer")
        }
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3, ihreKarten = grosseSammlung.toTypedArray())
            val karten = viewModel.state.remainingCards
            assertTrue(karten.size >= 260, "der Stapel enthaelt die ganze Sammlung")

            pairing.failWith = PairingError.NO_CONNECTION
            karten.take(250).forEach { viewModel.onSwiped(it.id, liked = false) }
            assertTrue(pairing.receivedVotes.isEmpty())

            pairing.failWith = null
            nachfragen()

            assertEquals(250, pairing.receivedVotes.size)
            assertEquals(karten.take(250).map { it.id }, pairing.receivedVotes.map { it.recipeId })
            assertTrue(
                pairing.voteRequests.all { it <= FakePairingRepository.MAX_VOTES_PER_REQUEST },
                "keine Anfrage bringt mehr mit, als der Dienst liest: ${pairing.voteRequests}",
            )
        }
    }

    @Test
    fun `scheitert das Abgeben der eigenen Karten am Netz, wird es beim naechsten Nachfragen wiederholt`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            pairing.failNextContributions = 1

            viewModel.onStart()

            // Die Runde sammelt, aber die eigenen Karten sind nicht angekommen.
            assertEquals(MultiplayerStep.SAMMELN, viewModel.state.step)
            assertTrue(pairing.myContributions.isEmpty())
            assertTrue(viewModel.state.isOffline)

            nachfragen()

            // Sonst wartete die andere Person fuer immer auf einen Stapel, der nie entsteht.
            assertEquals(4, pairing.myContributions.getValue(0).size)
            assertTrue(viewModel.state.hasContributed)
            assertFalse(viewModel.state.isOffline)
        }
    }

    @Test
    fun `eine unterbrochene Runde laesst sich fortsetzen - mit Stapel und eigenen Entscheidungen`() = runTest {
        val erstes = createViewModel()
        mitViewModel(erstes) { viewModel ->
            bisZumStapel(viewModel)
            viewModel.onSwiped(
                viewModel.state.remainingCards
                    .first()
                    .id,
                liked = true,
            )
        }
        // mitViewModel hat den Bildschirm verlassen - die Runde laeuft beim Dienst weiter.
        assertEquals(CODE, erstes.state.resumableCode)
        assertEquals(MultiplayerStep.START, erstes.state.step)

        mitViewModel(createViewModel()) { viewModel ->
            assertEquals(CODE, viewModel.state.resumableCode)

            viewModel.onResume()

            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
            assertEquals(5, viewModel.state.remainingCards.size)
            assertEquals(1, viewModel.state.decided.size)
            // Auch die Entscheidung von vor dem Unterbruch laesst sich noch zuruecknehmen.
            assertTrue(viewModel.state.canUndo)
            assertNull(viewModel.state.resumableCode)
        }
    }

    @Test
    fun `im Funkloch gewischt und unterbrochen - beim Fortsetzen kommt alles an`() = runTest {
        val erstes = createViewModel()
        bisZumStapel(erstes)
        val (erste, zweite) = erstes.state.remainingCards
        pairing.failWith = PairingError.NO_CONNECTION
        erstes.onSwiped(erste.id, liked = true)
        erstes.onSwiped(zweite.id, liked = false)

        // Der Bildschirm verspricht: "Deine Entscheidungen werden nachgereicht."
        erstes.onLeave()
        pairing.failWith = null

        mitViewModel(createViewModel()) { viewModel ->
            viewModel.onResume()
            assertEquals(setOf(erste.id, zweite.id), viewModel.state.decided)
            nachfragen()

            assertEquals(listOf(SharedVote(erste.id, true), SharedVote(zweite.id, false)), pairing.receivedVotes)
            assertEquals(
                emptyList<SharedVote>(),
                activeRounds.round?.unsentVotes,
                "was ankam, wird nicht weiter gemerkt",
            )
        }
    }

    @Test
    fun `mit Netz wird beim Wischen nichts auf das Geraet geschrieben`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            val bisher = activeRounds.saves

            viewModel.state.remainingCards
                .take(4)
                .forEach { viewModel.onSwiped(it.id, liked = true) }

            assertEquals(4, pairing.receivedVotes.size)
            assertEquals(bisher, activeRounds.saves)
        }
    }

    @Test
    fun `im Funkloch gewischt und dann beendet Android die App - auch das kommt an`() = runTest {
        val erstes = createViewModel()
        bisZumStapel(erstes)
        val karten = erstes.state.remainingCards.take(3)
        pairing.failWith = PairingError.NO_CONNECTION
        karten.forEach { erstes.onSwiped(it.id, liked = true) }
        erstes.onUndo()
        erstes.viewModelScope.cancel()
        pairing.failWith = null

        mitViewModel(createViewModel()) { viewModel ->
            viewModel.onResume()
            nachfragen()

            // Die zurueckgenommene liegt wieder oben, die beiden anderen sind beim Dienst.
            assertEquals(karten.take(2).map { it.id }.toSet(), viewModel.state.decided)
            assertEquals(4, viewModel.state.remainingCards.size)
            assertEquals(listOf(true, true, true, null), pairing.receivedVotes.map { it.liked })
        }
    }

    @Test
    fun `in der Lobby faellt auf, dass die Nuesse fehlen - nach dem Fortsetzen gelten sie fuer beide`() = runTest {
        mitViewModel { viewModel ->
            beitreten(viewModel, DietaryFilter(dislikes = setOf(Dislike.FISCH)))
            viewModel.onLeave()

            viewModel.onOwnIntoleranceToggle(Intolerance.NUESSE)
            viewModel.onResume()

            assertEquals(MultiplayerStep.LOBBY, viewModel.state.step)
            assertEquals(
                DietaryFilter(intolerances = setOf(Intolerance.NUESSE), dislikes = setOf(Dislike.FISCH)),
                viewModel.state.restrictions,
            )
            assertNull(viewModel.state.error)
        }
    }

    @Test
    fun `wer die Nuesse in den Vorlieben nachtraegt und dann fortsetzt, hat sie in der Runde`() = runTest {
        val vorlieben = FakeUserProfileRepository(UserProfile(country = Country.SCHWEIZ))
        val erstes = createViewModel(profileRepository = vorlieben)
        beitreten(erstes)
        erstes.onLeave()
        // Der Weg in den Tab "Vorlieben" schliesst den Bildschirm: Was danach kommt, ist ein neuer.
        erstes.viewModelScope.cancel()
        vorlieben.update { it.copy(intolerances = setOf(Intolerance.NUESSE), dislikes = setOf(Dislike.PILZE)) }

        mitViewModel(createViewModel(profileRepository = vorlieben)) { viewModel ->
            viewModel.onResume()

            assertEquals(setOf(Intolerance.NUESSE), viewModel.state.restrictions.intolerances)
            assertEquals(setOf(Dislike.PILZE), viewModel.state.restrictions.dislikes)
            assertNull(viewModel.state.error)
        }
    }

    @Test
    fun `kommt der Nachtrag aus den Vorlieben zu spaet, sagt es die App auch nach einem Neustart`() = runTest {
        val vorlieben = FakeUserProfileRepository(UserProfile(country = Country.SCHWEIZ))
        val erstes = createViewModel(profileRepository = vorlieben)
        beitreten(erstes)
        erstes.onLeave()
        erstes.viewModelScope.cancel()
        pairing.partnerStarts()
        vorlieben.update { it.copy(intolerances = setOf(Intolerance.NUESSE)) }

        mitViewModel(createViewModel(profileRepository = vorlieben)) { viewModel ->
            viewModel.onResume()

            assertEquals(PairingError.TOO_LATE, viewModel.state.error)
        }
    }

    @Test
    fun `den Code noch einmal eintippen ist dasselbe wie fortsetzen`() = runTest {
        val erstes = createViewModel()
        bisZumStapel(erstes)
        val erste = erstes.state.remainingCards.first()
        pairing.failWith = PairingError.NO_CONNECTION
        erstes.onSwiped(erste.id, liked = true)
        erstes.onLeave()
        erstes.onOwnIntoleranceToggle(Intolerance.NUESSE)
        pairing.failWith = null

        mitViewModel(erstes) { viewModel ->
            viewModel.onCodeInputChange(CODE)
            viewModel.onJoin()
            assertEquals(setOf(erste.id), viewModel.state.decided)
            assertEquals(PairingError.TOO_LATE, viewModel.state.error)
            nachfragen()

            assertEquals(listOf(SharedVote(erste.id, true)), pairing.receivedVotes)
        }
    }

    @Test
    fun `dasselbe anders geschrieben ist nicht zu spaet - es gilt ja schon`() = runTest {
        mitViewModel { viewModel ->
            beitreten(viewModel, DietaryFilter(customDislikes = listOf("Rüebli", "Rueebli")))
            viewModel.onLeave()
            pairing.partnerStarts()

            viewModel.onOwnCustomDislikeAdd("rueebli")
            viewModel.onResume()

            assertNull(viewModel.state.error)
        }
    }

    @Test
    fun `hat die Runde schon begonnen, sagt die App, dass die Nuesse zu spaet kommen`() = runTest {
        mitViewModel { viewModel ->
            beitreten(viewModel)
            viewModel.onLeave()
            pairing.partnerStarts()

            viewModel.onOwnIntoleranceToggle(Intolerance.NUESSE)
            viewModel.onResume()

            assertEquals(MultiplayerStep.SAMMELN, viewModel.state.step)
            assertEquals(PairingError.TOO_LATE, viewModel.state.error)
        }
    }

    @Test
    fun `wer nichts geaendert hat, traegt beim Fortsetzen auch nichts nach`() = runTest {
        // Vegan steht in den Vorlieben, fuer diese Runde war es abgewaehlt. Nach einem Neustart
        // der App stehen wieder die Vorlieben da - das darf die Runde nicht ploetzlich vegan machen.
        val vegan = UserProfile(country = Country.SCHWEIZ, diets = setOf(Diet.VEGAN))
        val erstes = createViewModel(vegan)
        erstes.onOwnMainDiet(null)
        erstes.onHost()
        erstes.viewModelScope.cancel()

        mitViewModel(createViewModel(vegan)) { viewModel ->
            viewModel.onResume()

            assertEquals(DietaryFilter(), viewModel.state.restrictions)
            assertNull(viewModel.state.error)
        }
    }

    @Test
    fun `schaut niemand hin, wird selten gefragt - und nach zehn Minuten gar nicht mehr`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            val anfangs = pairing.stateRequests
            advanceTimeBy(60_000L)
            val jeMinute = pairing.stateRequests - anfangs
            assertEquals(24, jeMinute, "vor Augen: alle zweieinhalb Sekunden")

            viewModel.onVisibilityChange(visible = false)
            advanceTimeBy(5_000L)
            val versteckt = pairing.stateRequests
            advanceTimeBy(60_000L)
            assertEquals(4, pairing.stateRequests - versteckt, "im Hintergrund: alle fuenfzehn")

            advanceTimeBy(12 * 60 * 60_000L)
            assertTrue(pairing.stateRequests - versteckt <= 40, "eine vergessene Runde fragt nicht die ganze Nacht")

            // Zurueck auf dem Bildschirm: sofort, nicht erst beim naechsten Takt.
            val zuletzt = pairing.stateRequests
            viewModel.onVisibilityChange(visible = true)
            runCurrent()
            assertEquals(zuletzt + 1, pairing.stateRequests)
        }
    }

    @Test
    fun `auch im Hintergrund kommen die eigenen Karten in den Stapel`() = runTest {
        // Der Code geht gerade per Nachricht hinaus, da startet die andere Person schon.
        mitViewModel { viewModel ->
            beitreten(viewModel)
            viewModel.onVisibilityChange(visible = false)
            advanceTimeBy(5_000L)
            pairing.partnerStarts()

            advanceTimeBy(20_000L)

            assertEquals(4, pairing.myContributions.getValue(0).size)
        }
    }

    @Test
    fun `antwortet der Dienst nicht, wird der Abstand groesser - und danach wieder klein`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            pairing.failWith = PairingError.NO_CONNECTION
            val vorher = pairing.stateRequests
            advanceTimeBy(60_000L)
            assertTrue(pairing.stateRequests - vorher in 6..9, "es waren ${pairing.stateRequests - vorher}")

            pairing.failWith = null
            advanceTimeBy(10_100L)
            assertFalse(viewModel.state.isOffline)
            val wieder = pairing.stateRequests
            advanceTimeBy(25_000L)
            assertEquals(10, pairing.stateRequests - wieder)
        }
    }

    // ------------------------------------------------------------------ sofort loeschen

    @Test
    fun `wer eroeffnet hat, kann die Runde mittendrin sofort loeschen`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)

            viewModel.onDeleteRound()

            assertTrue(pairing.closed)
            assertEquals(MultiplayerStep.START, viewModel.state.step)
            assertTrue(viewModel.state.isDeleted)
            assertNull(activeRounds.round)
        }
    }

    @Test
    fun `auch nach dem Ende laesst sie sich loeschen - die eigenen Treffer bleiben stehen`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val risottoKarte = viewModel.kennung("Risotto")
            viewModel.onSwiped(risottoKarte, liked = true)
            pairing.partnerVotes(risottoKarte, liked = true)
            nachfragen()

            viewModel.onDeleteRound()

            assertTrue(pairing.closed)
            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(listOf("Risotto"), viewModel.state.matches.map { it.title })
            assertTrue(viewModel.state.isDeleted)
            assertNull(activeRounds.round, "fortsetzen laesst sich nicht mehr, was es nicht mehr gibt")
        }
    }

    @Test
    fun `klappt das Loeschen nicht, steht genau das da - und nicht, dass es nachgereicht wird`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            pairing.failWith = PairingError.NO_CONNECTION

            viewModel.onDeleteRound()

            assertFalse(pairing.closed)
            assertFalse(viewModel.state.isDeleted)
            assertEquals(PairingError.NOT_DELETED, viewModel.state.error)
            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
        }
    }

    @Test
    fun `die eingeladene Person kann nicht loeschen`() = runTest {
        mitViewModel { viewModel ->
            beitreten(viewModel)

            viewModel.onDeleteRound()

            assertFalse(pairing.closed)
            assertEquals(MultiplayerStep.LOBBY, viewModel.state.step)
        }
    }

    @Test
    fun `gibt es die Runde nicht mehr, fuehrt das zurueck an den Anfang - mit einer Erklaerung`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)

            pairing.vanish()
            nachfragen()

            assertEquals(MultiplayerStep.START, viewModel.state.step)
            assertEquals(PairingError.UNKNOWN_CODE, viewModel.state.error)
            assertNull(viewModel.state.resumableCode)
            assertNull(activeRounds.round)
        }
    }

    @Test
    fun `aus einer eingefuegten Einladung wird der Code genommen`() = runTest {
        mitViewModel { viewModel ->
            viewModel.onCodeInputChange(
                "Lass uns zusammen entscheiden, was wir kochen! Mein Rezeptli-Code: ABC234",
            )
            assertEquals("ABC234", viewModel.state.codeInput)

            // Von Hand getippt bleibt alles, wie es war.
            viewModel.onCodeInputChange("abc 2")
            assertEquals("ABC 2", viewModel.state.codeInput)
        }
    }

    @Test
    fun `ein unbekannter Code wird erklaert, ohne eine Runde zu beginnen`() = runTest {
        mitViewModel { viewModel ->
            viewModel.onCodeInputChange("falsch")
            viewModel.onJoin()

            assertEquals(MultiplayerStep.START, viewModel.state.step)
            assertEquals(PairingError.UNKNOWN_CODE, viewModel.state.error)
            assertNull(activeRounds.round)

            viewModel.onDismissError()
            assertNull(viewModel.state.error)
        }
    }

    @Test
    fun `wer in der Lobby aufhoert, meldet sich ab, auch wenn der Bildschirm schon zu ist`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHost()
        pairing.delayMs = 2_000

        viewModel.onEndRound()
        viewModel.viewModelScope.cancel()
        advanceUntilIdle()

        assertTrue(pairing.closed)
    }

    @Test
    fun `wer in der Lobby allein aufhoert, loescht die Runde beim Dienst`() = runTest {
        mitViewModel { viewModel ->
            viewModel.onHost()

            viewModel.onEndRound()

            assertTrue(pairing.closed)
            assertEquals(MultiplayerStep.START, viewModel.state.step)
            assertNull(viewModel.state.resumableCode)
            assertNull(activeRounds.round)
        }
    }

    // ------------------------------------------------------------------ mehr zur Karte

    @Test
    fun `antippen zeigt die Zutaten - aus der eigenen Sammlung, von der Seite, oder ehrlich nichts`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)

            // Mein eigenes, selbst erfasstes Rezept: Die Zutaten liegen auf dem Telefon.
            viewModel.onInfoRequest(viewModel.kennung("Omas Gratin"))
            assertEquals(
                listOf("Kartoffeln", "Rahm"),
                viewModel.state.info
                    ?.ingredients
                    ?.map { it.name },
            )
            assertFalse(viewModel.state.info!!.isPartnersOwn)
            // Ohne Mengen laesst sich nichts schaetzen - das Blatt sagt das, statt zu schweigen.
            assertTrue(viewModel.state.info!!.showsNutrition)
            assertNull(viewModel.state.info!!.nutrition)

            // Ein Rezept der anderen Person aus dem Netz: Die Zutaten kommen von der Seite.
            viewModel.onInfoRequest(viewModel.kennung("Risotto"))
            assertEquals(listOf("300 g Risottoreis", "1 l Bouillon"), viewModel.state.info?.lines)
            assertEquals("Quelle B", viewModel.state.info?.sourceName)
            assertEquals(risottoUrl, viewModel.state.info?.sourceUrl)
            // ... und darunter die Schaetzung pro Portion: 1050 kcal Reis und etwas Bouillon, durch vier.
            val werte = viewModel.state.info!!
                .nutrition!!
            assertTrue(werte.isEstimate)
            assertTrue(werte.kcal!!.amount in 260..290, "geschaetzt: ${werte.kcal}")

            // Ein selbst erfasstes Rezept der anderen Person: Davon wurde nur der Titel geteilt.
            viewModel.onInfoRequest(viewModel.kennung("Beats Eintopf"))
            assertTrue(viewModel.state.info!!.isPartnersOwn)
            assertFalse(viewModel.state.info!!.hasIngredients)
            assertFalse(viewModel.state.info!!.showsNutrition)

            viewModel.onInfoDismiss()
            assertNull(viewModel.state.info)
            assertEquals(6, viewModel.state.remainingCards.size, "Ansehen entscheidet nichts")
        }
    }

    // ------------------------------------------------------------------ Treffer uebernehmen

    /** Spielt eine Runde, an deren Ende drei Treffer stehen: ein eigenes, ein fremdes aus dem Netz, ein fremdes eigenes. */
    private fun TestScope.dreiTreffer(viewModel: MultiplayerViewModel) {
        bisZumStapel(viewModel, ziel = 3)
        val treffer =
            setOf(viewModel.kennung("Rösti"), viewModel.kennung("Risotto"), viewModel.kennung("Beats Eintopf"))
        pairing.partnerVotesAll { it.recipeId in treffer }
        viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = it.id in treffer) }
        assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
    }

    private val eintopfInhalt = SharedContent(
        instructions = "Alles in den Topf, eine Stunde köcheln.",
        steps = listOf("Gemüse schneiden.", "Eine Stunde köcheln."),
        ingredients = listOf(
            SharedIngredient(name = "Kartoffeln", amount = 500.0, unit = "GRAMM"),
            SharedIngredient(name = "Lauch", amount = 2.0),
            SharedIngredient(name = "Salz"),
        ),
        servings = 4,
        prepTimeMinutes = 70,
    )

    /** Laesst die Wartezeit zwischen zwei Ladeversuchen vergehen. */
    private fun TestScope.ladenAbwarten() {
        advanceTimeBy(RETRY_MS)
        runCurrent()
    }

    @Test
    fun `Treffer behalten - das eigene bleibt, das fremde wird geholt, die Einkaufsliste bleibt leer`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            pairing.partnerShares(
                viewModel.state.matches
                    .first { it.title == "Beats Eintopf" }
                    .recipeId,
                eintopfInhalt,
            )

            viewModel.onKeepMatches()
            runCurrent()

            val stand = viewModel.state.import
            assertEquals(3, stand.kept.size)
            assertFalse(stand.isBusy)
            assertFalse(stand.hasProblems)
            // Das Risotto der anderen Person liegt jetzt in der eigenen Sammlung ...
            assertTrue(sammlung.visible(RecipeFilter()).any { it.title == "Risotto" })
            // ... die Rösti nicht doppelt ...
            assertEquals(1, sammlung.visible(RecipeFilter()).count { it.title == "Rösti" })
            // ... und auf der Einkaufsliste steht nichts: Behalten heisst nicht einkaufen.
            assertTrue(shoppingRepository.getItems().isEmpty())
            assertNull(stand.listItems)
        }
    }

    @Test
    fun `ein selbst erfasstes Rezept der anderen Person kommt mit Zutaten und Schritten an`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            val karte = viewModel.state.matches.first { it.title == "Beats Eintopf" }

            // Ihr Telefon hat den Inhalt noch nicht geschickt: Das ist kein Fehler, nur zu frueh.
            viewModel.onKeepMatches()
            runCurrent()
            assertEquals(2, viewModel.state.import.kept.size)
            assertEquals(1, viewModel.state.import.notYetShared)
            assertEquals(0, viewModel.state.import.notLoaded)
            assertEquals(MatchAction.KEEP, viewModel.state.import.retry)

            pairing.partnerShares(karte.recipeId, eintopfInhalt)
            viewModel.onRetryImport()
            runCurrent()

            assertEquals(3, viewModel.state.import.kept.size)
            assertFalse(viewModel.state.import.hasProblems)
            val eintopf = sammlung.getRecipe(
                viewModel.state.import.kept
                    .getValue(karte.recipeId),
            )!!
            assertEquals("Beats Eintopf", eintopf.title)
            assertEquals(listOf("Kartoffeln", "Lauch", "Salz"), eintopf.ingredients.map { it.name })
            assertEquals(500.0, eintopf.ingredients.first().amount)
            assertEquals(IngredientUnit.GRAMM, eintopf.ingredients.first().unit)
            assertEquals(2, eintopf.steps.size)
            assertEquals(4, eintopf.servings)
            assertNull(eintopf.sourceUrl)
        }
    }

    @Test
    fun `das eigene selbst erfasste Rezept wird beim Treffer von selbst hinterlegt - und nur dieses`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val gratinKarte = viewModel.kennung("Omas Gratin")

            // Solange gewischt wird, verlaesst kein Rezeptinhalt das Geraet.
            viewModel.onSwiped(gratinKarte, liked = true)
            viewModel.onSwiped(viewModel.kennung("Lachs mit Reis"), liked = true)
            assertTrue(pairing.sharedContents.isEmpty())

            pairing.partnerVotes(gratinKarte, liked = true)
            nachfragen()

            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(setOf(gratinKarte), pairing.sharedContents.keys)
            val inhalt = pairing.sharedContents.getValue(gratinKarte)
            assertEquals(listOf("Kartoffeln", "Rahm"), inhalt.ingredients.map { it.name })
            assertEquals("In der Pfanne anbraten.", inhalt.instructions)
        }
    }

    @Test
    fun `scheitert das Hinterlegen am Netz, wird es nachgeholt - auch wenn die Runde schon zu Ende ist`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val gratinKarte = viewModel.kennung("Omas Gratin")
            pairing.failNextContentCalls = 2

            viewModel.onSwiped(gratinKarte, liked = true)
            pairing.partnerVotes(gratinKarte, liked = true)
            nachfragen()
            assertTrue(pairing.sharedContents.isEmpty())

            advanceTimeBy(SHARE_WAIT_MS)
            runCurrent()

            assertEquals(setOf(gratinKarte), pairing.sharedContents.keys)
        }
    }

    @Test
    fun `antwortet eine Rezeptseite nicht, sagt die App es - und erneut versuchen holt genau das nach`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            pairing.partnerShares(
                viewModel.state.matches
                    .first { it.title == "Beats Eintopf" }
                    .recipeId,
                eintopfInhalt,
            )
            web.unreachable = setOf(risottoUrl)

            viewModel.onKeepMatches()
            ladenAbwarten()

            // Zwei Anlaeufe, bevor die App aufgibt - ein einzelner Aussetzer soll nicht auffallen.
            assertEquals(2, web.loadCalls.count { it == risottoUrl })
            assertEquals(2, viewModel.state.import.kept.size)
            assertEquals(1, viewModel.state.import.notLoaded)
            assertEquals(MatchAction.KEEP, viewModel.state.import.retry)

            web.unreachable = emptySet()
            viewModel.onRetryImport()
            runCurrent()

            assertEquals(3, viewModel.state.import.kept.size)
            assertFalse(viewModel.state.import.hasProblems)
            assertNull(viewModel.state.import.retry)
            // Geholt wurde beim zweiten Mal nur, was gefehlt hat.
            assertEquals(3, web.loadCalls.count { it == risottoUrl })
            assertEquals(1, sammlung.visible(RecipeFilter()).count { it.title == "Beats Eintopf" })
        }
    }

    @Test
    fun `sind alle Treffer untergebracht, ist die Runde erledigt - sonst bleibt sie gemerkt`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val risottoKarte = viewModel.kennung("Risotto")
            viewModel.onSwiped(risottoKarte, liked = true)
            pairing.partnerVotes(risottoKarte, liked = true)
            nachfragen()

            web.unreachable = setOf(risottoUrl)
            viewModel.onKeepMatches()
            advanceTimeBy(RETRY_MS)
            assertEquals(1, viewModel.state.import.notLoaded)
            assertEquals(CODE, activeRounds.round?.code, "nach einem Neustart laesst es sich noch einmal versuchen")

            web.unreachable = emptySet()
            viewModel.onRetryImport()
            runCurrent()

            // Sonst stuende nach einem Neustart "Runde fortsetzen" da - und beim Verlassen die
            // Behauptung, der Treffer sei noch nirgends gespeichert.
            assertEquals(1, viewModel.state.import.kept.size)
            assertNull(activeRounds.round)
        }
    }

    @Test
    fun `fertig fragt nur nach, solange mit den Treffern nichts geschehen ist`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            // Die Treffer stehen da, aber noch nirgends: Wer jetzt geht, verliert sie.
            assertTrue(viewModel.state.hasUnusedMatches)

            viewModel.onKeepMatches()
            runCurrent()

            assertTrue(viewModel.state.import.hasOutcome)
            assertFalse(viewModel.state.hasUnusedMatches, "nach dem Behalten ist Fertig einfach fertig")
        }
    }

    @Test
    fun `auch der Wochenplan zaehlt als etwas, das mit den Treffern geschehen ist`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)

            viewModel.onAddToPlan()
            runCurrent()

            assertFalse(viewModel.state.hasUnusedMatches)
        }
    }

    @Test
    fun `ein Anlauf, bei dem sich nichts holen liess, hat nichts gerettet - es wird weiter nachgefragt`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val risottoKarte = viewModel.kennung("Risotto")
            pairing.partnerVotesAll { it.recipeId == risottoKarte }
            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = it.id == risottoKarte) }
            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            web.unreachable = setOf(risottoUrl)

            viewModel.onKeepMatches()
            ladenAbwarten()

            assertTrue(viewModel.state.import.keepTried)
            assertTrue(
                viewModel.state.import.kept
                    .isEmpty(),
            )
            assertTrue(viewModel.state.hasUnusedMatches)
        }
    }

    @Test
    fun `ohne Treffer und waehrend der Runde gibt es nichts zu verlieren`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel)
            assertFalse(viewModel.state.hasUnusedMatches, "waehrend des Wischens fragt Zurueck anders nach")

            viewModel.onEndRound()
            runCurrent()

            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertTrue(viewModel.state.matches.isEmpty())
            assertFalse(viewModel.state.hasUnusedMatches)
        }
    }

    @Test
    fun `Treffer in den Wochenplan - ein eigenes Rezept muss dafuer nicht geladen werden`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)

            viewModel.onAddToPlan()
            runCurrent()

            // Rösti (eigene Sammlung) und Risotto (von der Seite geholt) - der Eintopf ist noch nicht da.
            val stand = viewModel.state.import
            assertEquals(PlanSummary(added = 2), stand.plan)
            assertEquals(1, stand.notYetShared)
            assertEquals(MatchAction.PLAN, stand.retry)
            val geplant = planRepository.currentPlan().map { it.recipeId }
            assertTrue(roesti.id in geplant)
            assertEquals(2, geplant.size)
            assertFalse(roesti.sourceUrl in web.loadCalls)
            // Der Plan fuellt die Sammlung nicht: Das Risotto steht nur im Plan.
            assertFalse(sammlung.visible(RecipeFilter()).any { it.title == "Risotto" })
        }
    }

    /** Eine Woche, in der jeder Platz belegt ist - mittags und abends, Montag bis Sonntag. */
    private suspend fun volleWoche(gekocht: Set<Weekday> = emptySet()) {
        val fuellung = listOf(lachs, tofu, smoothie)
        val eintraege = Weekday.entries.flatMapIndexed { tag, wochentag ->
            MealSlot.entries.mapIndexed { zeit, slot ->
                PlanWrite(
                    day = wochentag,
                    slot = slot,
                    recipeId = fuellung[(tag * 2 + zeit) % fuellung.size].id,
                    servings = 2,
                    cost = 5.0,
                    label = MealLabel.ALLTAG,
                    cookedAt = 1L.takeIf { wochentag in gekocht },
                )
            }
        }
        planRepository.savePlan(eintraege, emptyList())
    }

    @Test
    fun `ist die Woche voll, wird gefragt - statt still nichts zu tun`() = runTest {
        volleWoche()
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)

            viewModel.onAddToPlan()
            runCurrent()

            val stand = viewModel.state.import
            assertEquals(PlanSummary(), stand.plan)
            assertEquals(2, stand.askToReplace, "Rösti und Risotto warten auf eine Antwort")
            assertEquals(14, planRepository.currentPlan().size)
            assertFalse(planRepository.currentPlan().any { it.recipeId == roesti.id })
        }
    }

    @Test
    fun `ersetzen tauscht nur Mahlzeiten, die noch nicht gekocht sind`() = runTest {
        val schonGekocht = Weekday.entries.toSet() - Weekday.SONNTAG
        volleWoche(gekocht = schonGekocht)
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            viewModel.onAddToPlan()
            runCurrent()

            viewModel.onReplaceInPlan()
            runCurrent()

            val stand = viewModel.state.import
            assertEquals(PlanSummary(replaced = 2), stand.plan)
            assertEquals(0, stand.askToReplace)
            assertEquals(0, stand.noRoom)
            val plan = planRepository.currentPlan()
            assertEquals(14, plan.size)
            // Nur der Sonntag war noch offen - dort stehen jetzt die Treffer.
            assertEquals(12, plan.count { it.isCooked })
            assertTrue(plan.filter { it.day == Weekday.SONNTAG }.any { it.recipeId == roesti.id })
            assertTrue(plan.filter { it.day != Weekday.SONNTAG }.none { it.recipeId == roesti.id })
        }
    }

    @Test
    fun `wer die Woche lassen will, wie sie ist, erfaehrt, was draussen bleibt`() = runTest {
        volleWoche()
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            viewModel.onAddToPlan()
            runCurrent()

            viewModel.onKeepPlanAsIs()

            assertEquals(0, viewModel.state.import.askToReplace)
            assertEquals(2, viewModel.state.import.noRoom)
            assertFalse(planRepository.currentPlan().any { it.recipeId == roesti.id })
        }
    }

    @Test
    fun `was schon im Plan steht, wird nicht doppelt geplant - und genau das steht dann da`() = runTest {
        planRepository.savePlan(
            listOf(PlanWrite(Weekday.MONTAG, MealSlot.ABEND, roesti.id, 2, 5.0, MealLabel.ALLTAG)),
            emptyList(),
        )
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)

            viewModel.onAddToPlan()
            runCurrent()

            assertEquals(PlanSummary(added = 1, alreadyPlanned = 1), viewModel.state.import.plan)
            assertEquals(1, planRepository.currentPlan().count { it.recipeId == roesti.id })
        }
    }

    // ------------------------------------------------------------------ Woche ueberschreiben

    private fun MultiplayerViewModel.treffer(titel: String) = state.matches.first { it.title == titel }.recipeId

    /**
     * Legt einen Treffer in der Tageswahl auf [tag].
     *
     * Der Vorschlag haengt vom heutigen Wochentag ab; steht der Treffer schon dort, waere ein
     * weiterer Tipp "weglassen" - also wird nur getippt, wenn es etwas zu aendern gibt.
     */
    private fun MultiplayerViewModel.lege(titel: String, tag: Weekday) {
        val karte = treffer(titel)
        if (state.import.week
                ?.placeOf(karte)
                ?.day != tag
        ) {
            onOverwriteDay(karte, tag)
        }
    }

    private fun TestScope.tageswahl(viewModel: MultiplayerViewModel) {
        viewModel.onOverwriteRequest()
        runCurrent()
    }

    private suspend fun tageImPlan(): Map<Long, Weekday> = planRepository.currentPlan().associate {
        it.recipeId to
            it.day
    }

    @Test
    fun `Woche ueberschreiben fragt zuerst nach den Tagen - mit einem Vorschlag fuer jeden Treffer`() = runTest {
        volleWoche()
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)

            tageswahl(viewModel)

            val woche = viewModel.state.import.week!!
            assertEquals(
                viewModel.state.matches
                    .map { it.recipeId }
                    .toSet(),
                woche.places.keys,
            )
            assertEquals(
                3,
                woche.places.values
                    .distinct()
                    .size,
            )
            // Noch ist nichts geschehen: Die Woche steht, und geholt wurde nichts.
            assertEquals(14, planRepository.currentPlan().size)
            assertTrue(web.loadCalls.isEmpty())
            assertFalse(viewModel.state.import.isBusy)
        }
    }

    @Test
    fun `ueberschreiben ersetzt die volle Woche - jeder Treffer steht am gewaehlten Tag`() = runTest {
        volleWoche(gekocht = setOf(Weekday.MONTAG))
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            pairing.partnerShares(viewModel.treffer("Beats Eintopf"), eintopfInhalt)
            tageswahl(viewModel)
            viewModel.lege("Rösti", Weekday.SAMSTAG)
            viewModel.lege("Risotto", Weekday.SONNTAG)
            viewModel.lege("Beats Eintopf", Weekday.MONTAG)

            viewModel.onOverwriteConfirm()
            runCurrent()

            val stand = viewModel.state.import
            assertNull(stand.week)
            assertFalse(stand.isBusy)
            assertEquals(PlanSummary(overwritten = 3), stand.plan)
            assertFalse(stand.hasProblems)
            assertNull(stand.retry)

            // Von den vierzehn Mahlzeiten der alten Woche steht keine mehr - auch die gekochten nicht.
            val plan = planRepository.currentPlan()
            assertEquals(
                listOf(Weekday.MONTAG, Weekday.SAMSTAG, Weekday.SONNTAG).map { PlanPlace(it, MealSlot.ABEND) },
                plan.map { it.place },
            )
            assertEquals(Weekday.SAMSTAG, tageImPlan()[roesti.id])
            assertTrue(plan.none { it.isCooked })
            // Die Rösti lag schon in der Sammlung und wurde nicht noch einmal geholt oder angelegt.
            assertFalse(roesti.sourceUrl in web.loadCalls)
            assertEquals(1, sammlung.everything.count { it.title == "Rösti" })
            // Wie jeder Plan fuellt auch dieser die Sammlung nicht.
            assertFalse(sammlung.visible(RecipeFilter()).any { it.title == "Risotto" })
        }
    }

    @Test
    fun `ist ein Tag schon vergeben, tauschen die beiden - und ein Treffer laesst sich weglassen`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            pairing.partnerShares(viewModel.treffer("Beats Eintopf"), eintopfInhalt)
            tageswahl(viewModel)
            viewModel.lege("Rösti", Weekday.DIENSTAG)
            viewModel.lege("Risotto", Weekday.MITTWOCH)
            viewModel.lege("Beats Eintopf", Weekday.DONNERSTAG)

            // Die Rösti soll auf den Mittwoch - dort steht das Risotto.
            viewModel.onOverwriteDay(viewModel.treffer("Rösti"), Weekday.MITTWOCH)
            val woche = viewModel.state.import.week!!
            assertEquals(Weekday.MITTWOCH, woche.placeOf(viewModel.treffer("Rösti"))?.day)
            assertEquals(Weekday.DIENSTAG, woche.placeOf(viewModel.treffer("Risotto"))?.day)

            // Den Eintopf gibt es diese Woche nicht: derselbe Tag noch einmal.
            viewModel.onOverwriteDay(viewModel.treffer("Beats Eintopf"), Weekday.DONNERSTAG)
            viewModel.onOverwriteConfirm()
            runCurrent()

            assertEquals(PlanSummary(overwritten = 2), viewModel.state.import.plan)
            assertEquals(listOf(Weekday.DIENSTAG, Weekday.MITTWOCH), planRepository.currentPlan().map { it.day })
            assertEquals(Weekday.MITTWOCH, tageImPlan()[roesti.id])
            // Was nicht in den Plan soll, wird auch nicht geholt.
            assertTrue(pairing.contentRequests.isEmpty())
        }
    }

    @Test
    fun `laesst sich ein Rezept nicht holen, wird mit dem Rest ueberschrieben - und es kommt spaeter dazu`() = runTest {
        volleWoche()
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            tageswahl(viewModel)
            viewModel.lege("Rösti", Weekday.MONTAG)
            viewModel.lege("Risotto", Weekday.DIENSTAG)
            viewModel.lege("Beats Eintopf", Weekday.MITTWOCH)

            // Der Eintopf ist ein selbst erfasstes Rezept der anderen Person und noch nicht hinterlegt.
            viewModel.onOverwriteConfirm()
            runCurrent()

            val stand = viewModel.state.import
            assertEquals(PlanSummary(overwritten = 2), stand.plan)
            assertEquals(1, stand.notYetShared)
            assertEquals(MatchAction.OVERWRITE, stand.retry)
            assertEquals(listOf(Weekday.MONTAG, Weekday.DIENSTAG), planRepository.currentPlan().map { it.day })

            pairing.partnerShares(viewModel.treffer("Beats Eintopf"), eintopfInhalt)
            viewModel.onRetryImport()
            runCurrent()

            // Der zweite Anlauf holt nur den Eintopf und legt ihn auf seinen Tag - der Rest bleibt stehen.
            assertEquals(1, viewModel.state.import.total)
            assertEquals(PlanSummary(overwritten = 3), viewModel.state.import.plan)
            assertFalse(viewModel.state.import.hasProblems)
            assertNull(viewModel.state.import.retry)
            val plan = planRepository.currentPlan()
            assertEquals(listOf(Weekday.MONTAG, Weekday.DIENSTAG, Weekday.MITTWOCH), plan.map { it.day })
            assertEquals(Weekday.MONTAG, tageImPlan()[roesti.id])
            assertEquals("Beats Eintopf", sammlung.getRecipe(plan.last().recipeId)?.title)
        }
    }

    @Test
    fun `laesst sich gar nichts holen, bleibt die Woche stehen - ein leerer Plan ist kein Ersatz`() = runTest {
        volleWoche()
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            web.unreachable = setOf(risottoUrl)
            tageswahl(viewModel)
            viewModel.lege("Risotto", Weekday.FREITAG)
            viewModel.lege("Beats Eintopf", Weekday.SAMSTAG)
            // Die Rösti - das einzige Rezept, das schon auf dem Telefon liegt - bleibt diesmal draussen.
            val roestiKarte = viewModel.treffer("Rösti")
            viewModel.onOverwriteDay(
                roestiKarte,
                viewModel.state.import.week!!
                    .placeOf(roestiKarte)!!
                    .day,
            )

            viewModel.onOverwriteConfirm()
            ladenAbwarten()

            val stand = viewModel.state.import
            assertNull(stand.plan)
            assertEquals(1, stand.notLoaded)
            assertEquals(1, stand.notYetShared)
            assertEquals(MatchAction.OVERWRITE, stand.retry)
            assertEquals(14, planRepository.currentPlan().size)

            // Sobald es klappt, ersetzt der zweite Anlauf die Woche - sie war ja noch die alte.
            web.unreachable = emptySet()
            pairing.partnerShares(viewModel.treffer("Beats Eintopf"), eintopfInhalt)
            viewModel.onRetryImport()
            runCurrent()

            assertEquals(PlanSummary(overwritten = 2), viewModel.state.import.plan)
            assertEquals(listOf(Weekday.FREITAG, Weekday.SAMSTAG), planRepository.currentPlan().map { it.day })
        }
    }

    @Test
    fun `die Tageswahl laesst sich schliessen, ohne dass etwas geschieht - die Wahl bleibt fuer spaeter`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            tageswahl(viewModel)
            viewModel.lege("Rösti", Weekday.SONNTAG)
            val gewaehlt = viewModel.state.import.week

            viewModel.onOverwriteDismiss()
            runCurrent()

            assertNull(viewModel.state.import.week)
            assertNull(viewModel.state.import.plan)
            assertTrue(planRepository.currentPlan().isEmpty())

            tageswahl(viewModel)
            assertEquals(gewaehlt, viewModel.state.import.week)
        }
    }

    @Test
    fun `nach dem Ueberschreiben laesst sich neu verteilen - ohne die Rezepte noch einmal zu laden`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            // Erst der uebliche Weg: Rösti und Risotto kommen auf freie Plaetze.
            viewModel.onAddToPlan()
            runCurrent()
            assertEquals(PlanSummary(added = 2), viewModel.state.import.plan)

            tageswahl(viewModel)
            viewModel.lege("Rösti", Weekday.MONTAG)
            viewModel.lege("Risotto", Weekday.DIENSTAG)
            viewModel.lege("Beats Eintopf", Weekday.MITTWOCH)
            viewModel.onOverwriteConfirm()
            runCurrent()
            // Was vorher gezaehlt wurde, stand im alten Plan - jetzt zaehlt nur noch die neue Woche.
            assertEquals(PlanSummary(overwritten = 2), viewModel.state.import.plan)

            // Doch lieber andersherum: Das Blatt geht mit der letzten Wahl wieder auf.
            tageswahl(viewModel)
            assertEquals(
                Weekday.MONTAG,
                viewModel.state.import.week
                    ?.placeOf(viewModel.treffer("Rösti"))
                    ?.day,
            )
            viewModel.lege("Rösti", Weekday.DIENSTAG)
            viewModel.onOverwriteConfirm()
            runCurrent()

            assertEquals(PlanSummary(overwritten = 2), viewModel.state.import.plan)
            assertEquals(Weekday.DIENSTAG, tageImPlan()[roesti.id])
            assertEquals(listOf(Weekday.MONTAG, Weekday.DIENSTAG), planRepository.currentPlan().map { it.day })
            // Das Risotto lag vom ersten Mal noch auf dem Telefon.
            assertEquals(1, web.loadCalls.count { it == risottoUrl })
        }
    }

    @Test
    fun `Zutaten kommen erst auf Wunsch auf die Einkaufsliste - fuer die genannte Personenzahl`() = runTest {
        mitViewModel { viewModel ->
            dreiTreffer(viewModel)
            viewModel.onKeepMatches()
            runCurrent()
            assertTrue(shoppingRepository.getItems().isEmpty())

            viewModel.onListRequest()
            assertTrue(viewModel.state.import.askPortions)
            viewModel.onAddToShoppingList(persons = 2)
            runCurrent()

            assertFalse(viewModel.state.import.askPortions)
            val liste = shoppingRepository.getItems()
            assertEquals(liste.size, viewModel.state.import.listItems)
            // Das Risotto ist fuer vier gedacht: 300 g Reis werden fuer zwei zu 150 g.
            assertEquals(150.0, liste.first { it.name.contains("Risottoreis") }.amount)
        }
    }

    // ------------------------------------------------------------------ das andere Telefon meldet sich nicht

    @Test
    fun `meldet sich das andere Telefon nicht, laeuft eine Frist - dann geht es allein los`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            viewModel.onStart()

            // Die eigenen Karten sind abgegeben; die der anderen Person fehlen.
            assertEquals(MultiplayerStep.SAMMELN, viewModel.state.step)
            assertTrue(viewModel.state.hasContributed)
            assertEquals(60, viewModel.state.waitSeconds)

            advanceTimeBy(10_000)
            runCurrent()
            assertTrue(
                viewModel.state.waitSeconds in 49..51,
                "Die Frist zaehlt herunter: ${viewModel.state.waitSeconds}",
            )

            pairing.contributionDeadlinePasses()
            nachfragen()

            assertEquals(MultiplayerStep.WISCHEN, viewModel.state.step)
            assertNull(viewModel.state.waitSeconds)
            assertEquals(
                listOf("Rösti", "Lachs mit Reis", "Tofu-Geschnetzeltes", "Omas Gratin"),
                viewModel.offeneTitel(),
            )
        }
    }

    // ------------------------------------------------------------------ neue Karten im Voraus

    @Test
    fun `neue Karten werden vorbereitet, sobald der halbe Stapel durch ist und das Ziel noch fehlt`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            assertEquals(0, web.deckPoolCalls)

            // Sechs Karten: nach der dritten ist die Haelfte durch.
            viewModel.state.remainingCards
                .take(2)
                .forEach { viewModel.onSwiped(it.id, liked = false) }
            assertEquals(0, web.deckPoolCalls, "noch nicht - es kann ja noch reichen")
            viewModel.onSwiped(
                viewModel.state.remainingCards
                    .first()
                    .id,
                liked = false,
            )
            runCurrent()
            assertEquals(1, web.deckPoolCalls)

            pairing.partnerVotesAll { false }
            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = false) }
            nachfragen()
            assertEquals(MultiplayerStep.FRAGE, viewModel.state.step)

            viewModel.onContinue()
            runCurrent()

            // Was vorbereitet war, geht sofort raus - es wird nicht noch einmal gesucht.
            assertEquals(1, web.deckPoolCalls)
            assertTrue(pairing.myContributions.getValue(1).isNotEmpty())
        }
    }

    @Test
    fun `im Funkloch laesst sich nichts vorbereiten - dann wird beim Weitermachen neu gesucht`() = runTest {
        // Zu zweit im Zug, jemand isst keinen Fisch: Beide Telefone pruefen im Tunnel neue Karten.
        mitViewModel(
            createViewModel(UserProfile(country = Country.SCHWEIZ, dislikes = setOf(Dislike.FISCH))),
        ) { viewModel ->
            bisZumStapel(viewModel, ziel = 3)
            web.unreachable = setOf(neuePasta.url, neueSuppe.url, neuerFisch.url)
            viewModel.state.remainingCards.forEach { viewModel.onSwiped(it.id, liked = false) }
            runCurrent()
            pairing.partnerVotesAll { false }
            web.unreachable = emptySet()
            nachfragen()
            assertEquals(MultiplayerStep.FRAGE, viewModel.state.step)

            viewModel.onContinue()
            advanceTimeBy(1_000L)

            assertEquals(
                setOf("Pasta Pesto", "Linsensuppe"),
                pairing.myContributions
                    .getValue(1)
                    .map { it.title }
                    .toSet(),
                "leer abgegeben hiesse: Die Runde endet, obwohl es Rezepte gaebe",
            )
        }
    }

    @Test
    fun `scheitert das Abgeben neuer Karten, gehen dieselben noch einmal hinaus - ohne neu zu suchen`() = runTest {
        mitViewModel { viewModel ->
            lobbyAlsGastgeber(viewModel)
            viewModel.onSourceChange(RoundSource.NEU)
            pairing.failNextContributions = 1

            viewModel.onStart()
            runCurrent()
            assertEquals(1, web.deckPoolCalls)
            nachfragen()

            assertTrue(pairing.myContributions.getValue(0).isNotEmpty())
            assertEquals(
                1,
                web.deckPoolCalls,
                "der Dienst wartet nur eine Minute - Suchen kostet davon bis zur Haelfte",
            )
        }
    }

    @Test
    fun `reichen die gespeicherten Rezepte, wird nichts vorbereitet`() = runTest {
        mitViewModel { viewModel ->
            bisZumStapel(viewModel, ziel = 1)
            val karte = viewModel.kennung("Rösti")
            pairing.partnerVotes(karte, liked = true)

            viewModel.onSwiped(karte, liked = true)
            nachfragen()

            assertEquals(MultiplayerStep.TREFFER, viewModel.state.step)
            assertEquals(0, web.deckPoolCalls)
        }
    }

    // ------------------------------------------------------------------ aus einer eigenen Wischrunde

    @Test
    fun `was in der eigenen Wischrunde gefiel, kommt mit in den Stapel - einmal`() = runTest {
        selectionHolder.set(
            listOf(
                SharedRecipe(
                    recipeId = 99L,
                    title = "Pasta Pesto",
                    sourceUrl = neuePasta.url,
                    imageUrl = neuePasta.imageUrl,
                ),
            ),
        )

        mitViewModel { viewModel ->
            assertEquals(1, viewModel.state.selectionCount)

            lobbyAlsGastgeber(viewModel)
            viewModel.onStart()

            val beitrag = pairing.myContributions.getValue(0).map { it.title }
            assertEquals("Pasta Pesto", beitrag.first())
            assertEquals(5, beitrag.size)
            assertEquals(0, viewModel.state.selectionCount)
        }
        assertTrue(selectionHolder.peek().isEmpty(), "Die Auswahl gilt fuer genau eine Runde")
    }

    private companion object {
        /** Etwas mehr als der Abstand, in dem die App beim Dienst nachfragt. */
        const val POLL_MS = 2_600L

        /** Etwas mehr als die Pause zwischen zwei Versuchen, eine Rezeptseite zu laden. */
        const val RETRY_MS = 1_300L

        /** Genug fuer alle Anlaeufe, den Inhalt eigener Treffer zu hinterlegen. */
        const val SHARE_WAIT_MS = 20_000L
    }
}
