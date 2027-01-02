package ch.rezeptli.app.domain.archive

import ch.rezeptli.app.domain.model.Ingredient
import ch.rezeptli.app.domain.model.IngredientUnit
import ch.rezeptli.app.domain.model.Recipe
import ch.rezeptli.app.domain.profile.Appliance
import ch.rezeptli.app.domain.profile.Country
import ch.rezeptli.app.domain.profile.Cuisine
import ch.rezeptli.app.domain.profile.Diet
import ch.rezeptli.app.domain.profile.Dislike
import ch.rezeptli.app.domain.profile.Intolerance
import ch.rezeptli.app.domain.profile.Market
import ch.rezeptli.app.domain.profile.MealSlot
import ch.rezeptli.app.domain.profile.Mood
import ch.rezeptli.app.domain.profile.RecipeChoice
import ch.rezeptli.app.domain.profile.StoreChain
import ch.rezeptli.app.domain.profile.UserProfile
import ch.rezeptli.app.domain.profile.Weekday
import ch.rezeptli.app.domain.settings.ThemeChoice
import ch.rezeptli.app.domain.steps.RecipeStep
import ch.rezeptli.app.fake.FakePhotoFiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Die Exportdatei: Was hinausgeht, muss genau so wieder hereinkommen - und was von
 * irgendwoher kommt, darf nichts anrichten.
 */
class RecipeArchiveTest {
    private val jpeg =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(200) { it.toByte() }
    private val png =
        byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(64)

    private val hackbraten = Recipe(
        id = 4L,
        title = "Omas Hackbraten",
        instructions = "Mischen und formen.\n\n60 Minuten backen.",
        steps = listOf(
            RecipeStep(id = 9L, recipeId = 4L, position = 0, text = "Mischen und formen."),
            RecipeStep(id = 10L, recipeId = 4L, position = 1, text = "60 Minuten backen.", timerMinutes = 60),
        ),
        ingredients = listOf(
            Ingredient(id = 1L, recipeId = 4L, name = "Hackfleisch", amount = 800.0, unit = IngredientUnit.GRAMM),
            Ingredient(
                id = 2L,
                recipeId = 4L,
                name = "Zwiebeln, fein gehackt",
                amount = 1.5,
                note = "\"die grossen\"",
                canonicalName = "Zwiebel",
                position = 1,
            ),
            Ingredient(id = 3L, recipeId = 4L, name = "Salz", position = 2),
        ),
        tags = listOf("Familie", "Ofen"),
        prepTimeMinutes = 90,
        servings = 6,
        photoUri = "file:///fotos/hackbraten.jpg",
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_500_000L,
        lastCookedAt = 1_700_000_900_000L,
        cookCount = 6,
    )

    private val roesti = Recipe(
        id = 5L,
        title = "Rösti",
        instructions = "Raffeln und braten.",
        ingredients = listOf(Ingredient(name = "Kartoffeln", amount = 1.0, unit = IngredientUnit.KILOGRAMM)),
        servings = 4,
        // Was die Quelle an Naehrwerten nennt, gehoert zum Rezept und reist mit.
        kcalPerServing = 310,
        proteinPerServing = 6.5,
        photoUri = "https://beispiel.ch/roesti.jpg",
        sourceUrl = "https://beispiel.ch/roesti",
        sourceName = "Beispiel",
    )

    private val ohneFoto = Recipe(id = 6L, title = "Butterbrot", instructions = "Streichen.")

    private val telefon = FakePhotoFiles(mapOf("file:///fotos/hackbraten.jpg" to jpeg))

    private fun exportiert(vararg rezepte: Recipe, fotos: PhotoFiles = telefon): ByteArray {
        val out = ByteArrayOutputStream()
        RecipeArchiveWriter().write(out, rezepte.toList(), exportedAt = 1_800_000_000_000L, photos = fotos)
        return out.toByteArray()
    }

    private fun gelesen(datei: ByteArray, ziel: FakePhotoFiles = FakePhotoFiles()): List<Recipe> =
        RecipeArchiveReader().read(ByteArrayInputStream(datei), ziel).recipes

    private fun vorliebenAus(datei: ByteArray): ArchivedPreferences? =
        RecipeArchiveReader().read(ByteArrayInputStream(datei), FakePhotoFiles()).preferences

    private fun zip(vararg eintraege: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            eintraege.forEach { (name, inhalt) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(inhalt)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun text(vararg rezepte: Recipe): ByteArray =
        RecipeArchive.encode(rezepte.map { ArchivedRecipe(it, null) }, exportedAt = 1L).toByteArray()

    private fun fehler(datei: ByteArray, ziel: FakePhotoFiles = FakePhotoFiles()): ArchiveError =
        assertThrows(ArchiveException::class.java) { gelesen(datei, ziel) }.error

    /** Was ein Rezept ausmacht - ohne das, was nur auf einem Telefon etwas bedeutet. */
    private fun Recipe.kern() = copy(
        id = 0L,
        photoUri = null,
        updatedAt = 0L,
        steps = steps.map { it.copy(id = 0L, recipeId = 0L) },
        ingredients = ingredients.map { it.copy(id = 0L, recipeId = 0L) },
    )

    @Test
    fun `was exportiert wird, kommt beim Einlesen genau so wieder heraus`() {
        val ziel = FakePhotoFiles()

        val zurueck = gelesen(exportiert(hackbraten, roesti, ohneFoto), ziel)

        assertEquals(listOf(hackbraten.kern(), roesti.kern(), ohneFoto.kern()), zurueck.map { it.kern() })
        // Nummern aus der alten Datenbank bedeuten auf dem neuen Telefon nichts.
        assertTrue(zurueck.all { it.id == 0L })
    }

    @Test
    fun `eigene Fotos reisen mit, Bilder aus dem Netz bleiben eine Adresse`() {
        val ziel = FakePhotoFiles()

        val (braten, kartoffeln, brot) = gelesen(exportiert(hackbraten, roesti, ohneFoto), ziel)

        // Das eigene Foto liegt jetzt auf dem neuen Telefon - unter neuem Namen, mit demselben Inhalt.
        assertTrue(braten.photoUri!!.startsWith("file:///fotos/neu-"))
        assertTrue(ziel.files.getValue(braten.photoUri!!).contentEquals(jpeg))
        assertEquals("https://beispiel.ch/roesti.jpg", kartoffeln.photoUri)
        assertNull(brot.photoUri)
        assertEquals(1, ziel.files.size)
    }

    @Test
    fun `die Datei ist ein gewoehnliches ZIP mit lesbarem Text`() {
        val eintraege = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(exportiert(hackbraten, roesti))).use { zip ->
            while (true) {
                val eintrag = zip.nextEntry ?: break
                eintraege[eintrag.name] = zip.readBytes()
            }
        }

        assertEquals(setOf("fotos/1.jpg", "rezepte.json"), eintraege.keys)
        assertTrue(eintraege.getValue("fotos/1.jpg").contentEquals(jpeg))
        val json = eintraege.getValue("rezepte.json").toString(Charsets.UTF_8)
        assertTrue("\"format\": \"rezeptli-rezepte\"" in json, json)
        assertTrue("\"titel\": \"Omas Hackbraten\"" in json)
        assertTrue("\"foto\": \"fotos/1.jpg\"" in json)
        assertTrue("\"einheit\": \"GRAMM\"" in json)
        // Wo die Datei auf dem alten Telefon lag, geht niemanden etwas an.
        assertFalse("hackbraten.jpg" in json)
    }

    @Test
    fun `fehlt ein Foto auf dem Telefon, geht das Rezept ohne Foto mit`() {
        val zurueck = gelesen(exportiert(hackbraten, fotos = FakePhotoFiles()))

        assertEquals("Omas Hackbraten", zurueck.single().title)
        assertNull(zurueck.single().photoUri)
    }

    @Test
    fun `auch die ausgepackte Textdatei laesst sich einlesen`() {
        val zurueck = gelesen(text(hackbraten, roesti))

        assertEquals(listOf("Omas Hackbraten", "Rösti"), zurueck.map { it.title })
        assertEquals(hackbraten.kern(), zurueck.first().kern())
    }

    @Test
    fun `irgendeine Datei ist keine Exportdatei`() {
        assertEquals(ArchiveError.NOT_AN_ARCHIVE, fehler("Liebe Oma, hier das Rezept".toByteArray()))
        assertEquals(ArchiveError.NOT_AN_ARCHIVE, fehler(ByteArray(0)))
        assertEquals(
            ArchiveError.NOT_AN_ARCHIVE,
            fehler("""{"format":"etwas-anderes","version":1,"rezepte":[]}""".toByteArray()),
        )
        assertEquals(ArchiveError.NOT_AN_ARCHIVE, fehler("""["rezeptli-rezepte"]""".toByteArray()))
        // Ein ZIP ohne die Rezepte darin - etwa ein Fotoalbum.
        assertEquals(ArchiveError.NOT_AN_ARCHIVE, fehler(zip("ferien/strand.jpg" to jpeg)))
    }

    @Test
    fun `eine Datei aus einer neueren App wird nicht halb verstanden, sondern abgelehnt`() {
        val neuer = """{"format":"rezeptli-rezepte","version":2,"rezepte":[{"titel":"Rösti"}]}"""

        assertEquals(ArchiveError.NEWER_VERSION, fehler(neuer.toByteArray()))
    }

    @Test
    fun `eine abgeschnittene Datei wird als beschaedigt erkannt und hinterlaesst keine Fotos`() {
        val ganz = exportiert(hackbraten, roesti)
        val ziel = FakePhotoFiles()

        val grund = fehler(ganz.copyOf(ganz.size / 2), ziel)

        assertTrue(grund == ArchiveError.UNREADABLE || grund == ArchiveError.NOT_AN_ARCHIVE, grund.name)
        assertTrue(ziel.files.isEmpty())
    }

    @Test
    fun `Namen aus dem Archiv werden nie zu Pfaden auf dem Telefon`() {
        val json = """{"format":"rezeptli-rezepte","version":1,"rezepte":[
            {"titel":"Falle","foto":"fotos/../../databases/rezeptli.db"},
            {"titel":"Auch Falle","foto":"/etc/hosts"},
            {"titel":"Harmlos","foto":"fotos/a.jpg"}]}"""
        val ziel = FakePhotoFiles()

        val zurueck = gelesen(
            zip(
                "fotos/../../databases/rezeptli.db" to jpeg,
                "fotos/a.jpg" to jpeg,
                "rezepte.json" to json.toByteArray(),
            ),
            ziel,
        )

        // Jedes Foto bekommt einen Namen, den die App selbst vergibt - der aus dem Archiv spielt keine Rolle.
        assertEquals(3, zurueck.size)
        assertTrue(ziel.files.keys.all { it.startsWith("file:///fotos/neu-") })
        assertNull(zurueck.first { it.title == "Auch Falle" }.photoUri)
        assertTrue(zurueck.mapNotNull { it.photoUri }.all { it in ziel.files })
    }

    @Test
    fun `als Foto zaehlt nur, was ein Bild ist`() {
        val json = """{"format":"rezeptli-rezepte","version":1,"rezepte":[
            {"titel":"Mit Programm","foto":"fotos/1.jpg"},{"titel":"Mit Bild","foto":"fotos/2.jpg"}]}"""
        val ziel = FakePhotoFiles()

        val zurueck = gelesen(
            zip(
                "fotos/1.jpg" to "#!/bin/sh\nrm -rf /".toByteArray(),
                "fotos/2.jpg" to png,
                "rezepte.json" to json.toByteArray(),
            ),
            ziel,
        )

        assertNull(zurueck.first { it.title == "Mit Programm" }.photoUri)
        assertTrue(ziel.files.getValue(zurueck.first { it.title == "Mit Bild" }.photoUri!!).contentEquals(png))
        assertEquals(1, ziel.files.size)
    }

    @Test
    fun `Fotos, auf die kein Rezept zeigt, bleiben nicht auf dem Telefon liegen`() {
        val json = """{"format":"rezeptli-rezepte","version":1,"rezepte":[{"titel":"Rösti","foto":"fotos/1.jpg"}]}"""
        val ziel = FakePhotoFiles()

        gelesen(zip("fotos/1.jpg" to jpeg, "fotos/verwaist.jpg" to png, "rezepte.json" to json.toByteArray()), ziel)

        assertEquals(1, ziel.files.size)
        assertTrue(
            ziel.files.values
                .single()
                .contentEquals(jpeg),
        )
    }

    @Test
    fun `ein uebergrosses Foto bricht das Einlesen ab, statt den Speicher zu fuellen`() {
        val json = """{"format":"rezeptli-rezepte","version":1,"rezepte":[{"titel":"Rösti","foto":"fotos/1.jpg"}]}"""
        // Fast nur Nullen: gepackt winzig, ausgepackt groesser als jedes Foto.
        val riesig = jpeg + ByteArray(10_000)
        val datei = zip("fotos/0.jpg" to jpeg, "fotos/1.jpg" to riesig, "rezepte.json" to json.toByteArray())
        val ziel = FakePhotoFiles()

        val grund = assertThrows(ArchiveException::class.java) {
            RecipeArchiveReader(maxPhotoBytes = 10_000).read(ByteArrayInputStream(datei), ziel)
        }.error

        assertEquals(ArchiveError.TOO_LARGE, grund)
        assertTrue(ziel.files.isEmpty())
    }

    @Test
    fun `fremde Dateien im Archiv werden uebergangen`() {
        val zurueck = gelesen(
            zip(
                "LIESMICH.txt" to "Hallo".toByteArray(),
                "rezepte.json" to text(roesti),
                "__MACOSX/._rezepte.json" to ByteArray(10),
            ),
        )

        assertEquals(listOf("Rösti"), zurueck.map { it.title })
    }

    @Test
    fun `unvollstaendige und unsinnige Angaben werden zurechtgestutzt statt uebernommen`() {
        val json = """{"format":"rezeptli-rezepte","version":1,"rezepte":[
            {"zubereitung":"Ohne Titel"},
            {"titel":"   "},
            "kein Rezept",
            {"titel":"Seltsam","zeitMinuten":-5,"portionen":9999,"quelleUrl":"javascript:alert(1)",
             "kcalProPortion":999999,"eiweissProPortion":-4,
             "foto":"file:///data/data/geheim","erstellt":-1,"zuletztGekocht":"gestern",
             "schritte":[{"text":"Rühren","timerMinuten":100000},{"timerMinuten":5},"nichts"],
             "zutaten":[{"name":"Mehl","menge":-3,"einheit":"FASS"},{"menge":2},{"name":"Zucker","menge":"viel"}],
             "tags":["a","a","",7]}
        ]}"""

        val seltsam = gelesen(json.toByteArray()).single()

        assertEquals("Seltsam", seltsam.title)
        assertNull(seltsam.prepTimeMinutes)
        assertNull(seltsam.servings)
        assertNull(seltsam.kcalPerServing)
        assertNull(seltsam.proteinPerServing)
        assertNull(seltsam.sourceUrl)
        assertNull(seltsam.photoUri)
        assertEquals(0L, seltsam.createdAt)
        assertNull(seltsam.lastCookedAt)
        assertEquals(0, seltsam.cookCount)
        assertEquals(listOf(RecipeStep(position = 0, text = "Rühren")), seltsam.steps)
        // Der Fliesstext fehlte - er wird aus den Schritten gebaut.
        assertEquals("Rühren", seltsam.instructions)
        assertEquals(
            listOf(Ingredient(name = "Mehl", position = 0), Ingredient(name = "Zucker", position = 1)),
            seltsam.ingredients,
        )
        assertEquals(listOf("a", "7"), seltsam.tags)
    }

    @Test
    fun `eine Datei von vor dem Kochzaehler - was einen Vermerk hat, wurde einmal gekocht`() {
        val json = """{"format":"rezeptli-rezepte","version":1,"rezepte":[
            {"titel":"Rösti","zuletztGekocht":1700000900000},
            {"titel":"Risotto"},
            {"titel":"Gulasch","zuletztGekocht":1700000900000,"oftGekocht":-3},
            {"titel":"Fondue","oftGekocht":4}
        ]}"""

        val gelesen = gelesen(json.toByteArray())

        assertEquals(listOf(1, 0, 1, 4), gelesen.map { it.cookCount })
    }

    // ------------------------------------------------------------------ Vorlieben

    private val vorlieben = ArchivedPreferences(
        profile = UserProfile(
            firstName = "Lena",
            country = Country.SCHWEIZ,
            cuisines = setOf(Cuisine.ITALIENISCH, Cuisine.ASIATISCH),
            diets = setOf(Diet.VEGETARISCH, Diet.KOHLENHYDRATARM),
            intolerances = setOf(Intolerance.NUESSE),
            dislikes = setOf(Dislike.PILZE, Dislike.KORIANDER),
            customDislikes = listOf("Rosinen", "Sellerie"),
            householdSize = 3,
            stores = listOf(StoreChain.COOP, StoreChain.MIGROS),
            cookDays = setOf(Weekday.MONTAG, Weekday.MITTWOCH, Weekday.SAMSTAG),
            mealSlots = setOf(MealSlot.ABEND),
            weeklyBudget = 180,
            moods = setOf(Mood.SCHNELL),
            appliances = setOf(Appliance.HERD, Appliance.BACKOFEN),
            recipeChoice = RecipeChoice.GESPEICHERT,
        ),
        theme = ThemeChoice.DUNKEL,
        reduceMotion = true,
    )

    private fun mitVorlieben(vorlieben: ArchivedPreferences?, vararg rezepte: Recipe): ByteArray {
        val out = ByteArrayOutputStream()
        RecipeArchiveWriter().write(out, rezepte.toList(), exportedAt = 1L, photos = telefon, preferences = vorlieben)
        return out.toByteArray()
    }

    @Test
    fun `die Vorlieben kommen so wieder heraus, wie sie hineingingen`() {
        val datei = mitVorlieben(vorlieben, roesti)

        assertEquals(vorlieben, vorliebenAus(datei))
        // Die Reihenfolge der Laeden zaehlt: Der erste ist der Hauptladen.
        assertEquals(StoreChain.COOP, vorliebenAus(datei)?.profile?.store)
        assertEquals(listOf("Rösti"), gelesen(datei).map { it.title })
    }

    @Test
    fun `eine Datei kann auch nur Vorlieben enthalten`() {
        val datei = mitVorlieben(vorlieben)

        assertEquals(vorlieben, vorliebenAus(datei))
        assertTrue(gelesen(datei).isEmpty())
    }

    @Test
    fun `ohne Vorlieben geschrieben, steht nichts davon in der Datei`() {
        val datei = mitVorlieben(null, roesti)

        assertNull(vorliebenAus(datei))
        val text = ZipInputStream(ByteArrayInputStream(datei)).use { zip ->
            generateSequence { zip.nextEntry }
                .first { it.name == RecipeArchive.JSON_ENTRY }
                .let { zip.readBytes().decodeToString() }
        }
        assertFalse(text.contains("vorlieben"))
    }

    @Test
    fun `ob die Einrichtung schon gelaufen ist, reist nicht mit`() {
        val eingerichtet = vorlieben.copy(profile = vorlieben.profile.copy(onboardingCompleted = true))

        assertEquals(false, vorliebenAus(mitVorlieben(eingerichtet))?.profile?.onboardingCompleted)
    }

    @Test
    fun `Vorlieben aus einer fremden Datei werden zurechtgestutzt wie beim Antippen in der App`() {
        val json = """{"format":"rezeptli-rezepte","version":1,"rezepte":[],"vorlieben":{
            "vorname":"  Ein sehr, sehr langer Name, der in kein Feld der App passen wuerde  ",
            "land":"DE",
            "kuechen":["ITALIENISCH","MARSIANISCH",7],
            "ernaehrung":["VEGAN","VEGETARISCH","KOHLENHYDRATARM","PESCETARISCH"],
            "unvertraeglichkeiten":["NUESSE","STEINE"],
            "abneigungen":"PILZE",
            "eigeneAbneigungen":["Rosinen","rosinen","ei","Sellerie"],
            "personen":400,
            "laeden":["MIGROS","DE_ALDI","DE_ALDI","DE_REWE","DE_EDEKA","DE_LIDL"],
            "kochtage":["MONTAG","FEIERTAG"],
            "mahlzeiten":["ABEND","FRUEHSTUECK"],
            "wochenbudget":5,
            "stimmungen":["SCHNELL","LEICHT","FAMILIE","COMFORT","PROTEIN"],
            "geraete":["HERD","WARPANTRIEB"],
            "aussehen":"NEON",
            "wenigerBewegung":"vielleicht"
        }}"""

        val gelesen = vorliebenAus(json.toByteArray())!!
        val profil = gelesen.profile

        assertEquals(40, profil.firstName.length)
        assertEquals(Country.DEUTSCHLAND, profil.country)
        assertEquals(setOf(Cuisine.ITALIENISCH), profil.cuisines)
        // Hoechstens eine Ernaehrungsform - die erste -, "kohlenhydratarm" ist unabhaengig davon.
        assertEquals(setOf(Diet.VEGAN, Diet.KOHLENHYDRATARM), profil.diets)
        assertEquals(setOf(Intolerance.NUESSE), profil.intolerances)
        assertTrue(profil.dislikes.isEmpty())
        // Keine Dubletten, nichts unter drei Buchstaben.
        assertEquals(listOf("Rosinen", "Sellerie"), profil.customDislikes)
        assertNull(profil.householdSize)
        // Nur Laeden, die es im Land gibt, jeder einmal und hoechstens drei - der erste bleibt der Hauptladen.
        assertEquals(listOf(StoreChain.DE_ALDI, StoreChain.DE_REWE, StoreChain.DE_EDEKA), profil.stores)
        assertTrue(profil.stores.all { it in Market.of(Country.DEUTSCHLAND).stores })
        assertEquals(setOf(Weekday.MONTAG), profil.cookDays)
        assertEquals(setOf(MealSlot.ABEND), profil.mealSlots)
        assertNull(profil.weeklyBudget)
        assertEquals(setOf(Mood.SCHNELL, Mood.LEICHT, Mood.FAMILIE), profil.moods)
        assertEquals(setOf(Appliance.HERD), profil.appliances)
        assertNull(gelesen.theme)
        assertNull(gelesen.reduceMotion)
    }

    @Test
    fun `Bilder werden an ihrem Anfang erkannt`() {
        fun bild(
            vararg bytes: Int,
        ) = RecipeArchiveReader.looksLikeImage(ByteArray(12) { bytes.getOrElse(it) { 0 }.toByte() })

        assertTrue(bild(0xFF, 0xD8, 0xFF))
        assertTrue(bild(0x89, 'P'.code, 'N'.code, 'G'.code))
        assertTrue(bild('G'.code, 'I'.code, 'F'.code, '8'.code))
        assertTrue(RecipeArchiveReader.looksLikeImage("RIFF....WEBP".toByteArray()))
        assertTrue(RecipeArchiveReader.looksLikeImage("\u0000\u0000\u0000\u0018ftypheic".toByteArray()))
        assertFalse(RecipeArchiveReader.looksLikeImage("PK\u0003\u0004........".toByteArray()))
        assertFalse(RecipeArchiveReader.looksLikeImage("<html><body>".toByteArray()))
        // Zu kurz, um irgendetwas zu sein.
        assertFalse(RecipeArchiveReader.looksLikeImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), length = 2))
    }

    @Test
    fun `tief verschachtelte Angaben bringen das Einlesen nicht zu Fall`() {
        // Ein paar Kilobyte genuegen, um das Lesen von Text in die Tiefe zu treiben, bis die App beendet wird.
        val tief = """{"format":"rezeptli-rezepte","version":1,"x":""" + "[".repeat(20_000) + "]".repeat(20_000) + "}"

        assertEquals(ArchiveError.UNREADABLE, fehler(tief.toByteArray()))
        assertEquals(ArchiveError.UNREADABLE, fehler(zip("rezepte.json" to tief.toByteArray())))

        // Klammern in einem Text zaehlen nicht.
        val harmlos = Recipe(title = "Klammern", instructions = "[".repeat(500) + "{\"[")
        assertEquals(harmlos.instructions, gelesen(text(harmlos)).single().instructions)
    }

    // ------------------------------------------- was die App sichert, muss sie auch einlesen koennen

    /** Winzige Grenzen, damit der Test keine Gigabytes braucht. */
    private val knapp = PhotoLimits(single = 999, total = 3_000, compact = 300)

    private fun mitFotos(anzahl: Int, bytes: Int): Pair<List<Recipe>, FakePhotoFiles> {
        val adressen = (1..anzahl).map { "file:///fotos/$it.jpg" }
        val rezepte = adressen.mapIndexed { i, foto -> Recipe(id = i + 1L, title = "Rezept $i", photoUri = foto) }
        return rezepte to FakePhotoFiles(adressen.associateWith { jpeg.copyOf(bytes) })
    }

    private fun sichern(rezepte: List<Recipe>, fotos: FakePhotoFiles): Pair<ArchiveSummary, List<Recipe>> {
        val out = ByteArrayOutputStream()
        val bericht = RecipeArchiveWriter(knapp).write(out, rezepte, exportedAt = 1L, photos = fotos)
        val zurueck = RecipeArchiveReader(maxPhotoBytes = 1_000)
            .read(ByteArrayInputStream(out.toByteArray()), FakePhotoFiles())
        return bericht to zurueck.recipes
    }

    @Test
    fun `ein zu grosses Foto geht verkleinert mit, statt die Sicherung unlesbar zu machen`() {
        val (rezepte, fotos) = mitFotos(anzahl = 2, bytes = 1_400)
        fotos.shrinksTo = 500

        val (bericht, zurueck) = sichern(rezepte, fotos)

        // Frueher sagte der Export "2 Rezepte exportiert" - und das Einlesen lehnte die ganze Datei ab.
        assertEquals(ArchiveSummary(recipes = 2, photos = 2, leftOut = 0), bericht)
        assertEquals(2, zurueck.count { it.photoUri != null })
    }

    @Test
    fun `laesst sich ein zu grosses Foto nicht verkleinern, fehlt es - und der Bericht sagt es`() {
        val (rezepte, fotos) = mitFotos(anzahl = 2, bytes = 1_400)
        fotos.files["file:///fotos/2.jpg"] = jpeg

        val (bericht, zurueck) = sichern(rezepte, fotos)

        assertEquals(ArchiveSummary(recipes = 2, photos = 1, leftOut = 1), bericht)
        assertEquals(listOf(false, true), zurueck.map { it.photoUri != null })
    }

    @Test
    fun `haben nicht alle Fotos Platz, gehen sie kleiner mit - statt dass die letzten fehlen`() {
        // Jedes fuer sich waere klein genug, zusammen sprengen sie die Grenze.
        val (rezepte, fotos) = mitFotos(anzahl = 8, bytes = 900)
        fotos.shrinksTo = 250

        val (bericht, zurueck) = sichern(rezepte, fotos)

        assertEquals(ArchiveSummary(recipes = 8, photos = 8, leftOut = 0), bericht)
        assertEquals(8, zurueck.count { it.photoUri != null })
    }

    @Test
    fun `mit Fotos wird gar nicht gepackt, ohne schon - und nie mittendrin gewechselt`() {
        val rezept = Recipe(id = 1L, title = "Lang", instructions = "a".repeat(50_000), photoUri = "file:///f.jpg")

        val mitFoto = exportiert(rezept, fotos = FakePhotoFiles(mapOf("file:///f.jpg" to jpeg + ByteArray(200_000))))
        val ohneFoto = exportiert(rezept.copy(photoUri = null))

        // Der Text koennte kleiner sein. Aber die Stufe zwischen zwei Eintraegen zu wechseln, zerstoert die Datei auf
        // Android 11 und 12 - und das faellt erst beim Einlesen auf.
        assertTrue(mitFoto.size in 250_000..256_000, "${mitFoto.size} Bytes")
        assertTrue(ohneFoto.size < 5_000, "${ohneFoto.size} Bytes")
    }

    @Test
    fun `ist das Telefon voll, bricht das Einlesen ab und laesst nichts zurueck`() {
        val (rezepte, fotos) = mitFotos(anzahl = 3, bytes = 400)
        val datei = exportiert(*rezepte.toTypedArray(), fotos = fotos)
        val voll = FakePhotoFiles().apply { room = 2 }

        assertEquals(ArchiveError.NO_SPACE, fehler(datei, voll))
        assertTrue(voll.files.isEmpty())
    }
}
