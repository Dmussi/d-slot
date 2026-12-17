package com.dmussi.dslot

import org.json.JSONArray

/**
 * The first-run setup's decisions, apart from Android (SetupWizard draws
 * its windows): when it shows, which step follows which, which systems of
 * the library still lack an emulator, each system's first choice, and the
 * last page's summary.
 */
internal object SetupWizardPlan {
    enum class Step { WELCOME, ROMS, GET_EMULATORS, CHOOSE_EMULATORS, SAVES, ARTWORK, DONE }

    /** The wizard's own flag: finished, or put off with SKIP FOR NOW. */
    const val DONE = "done"
    const val SKIPPED = "skipped"

    enum class Start { SHOW, MARK_DONE, NONE }

    /**
     * At D-Slot's start: `state` is the wizard's flag, `inProgress` the step
     * a first run was at when D-Slot last closed (Android may close it
     * behind a folder picker). An install that already has a ROM folder
     * (set up before the wizard existed) is marked done without showing it.
     */
    fun onStart(state: String?, inProgress: String?, hasRomFolder: Boolean): Start = when {
        state == DONE || state == SKIPPED -> Start.NONE
        inProgress != null -> Start.SHOW
        hasRomFolder -> Start.MARK_DONE
        else -> Start.SHOW
    }

    /** The flag after the wizard closes: a finished run is done; SKIP FOR
     *  NOW only marks a wizard that was never finished. */
    fun stateAfter(current: String?, finished: Boolean): String =
        if (finished || current == DONE) DONE else SKIPPED

    fun resumeStep(saved: String?): Step = Step.values().firstOrNull { it.name == saved } ?: Step.WELCOME

    fun next(step: Step): Step = Step.values()[(step.ordinal + 1).coerceAtMost(Step.values().size - 1)]

    fun back(step: Step): Step = Step.values()[(step.ordinal - 1).coerceAtLeast(0)]

    /** The steps between the welcome and the summary, counted. */
    const val COUNTED = 5

    /** "Step 2 of 5" on the counted steps, else null. */
    fun progress(step: Step): String? =
        if (step == Step.WELCOME || step == Step.DONE) null else "Step ${step.ordinal} of $COUNTED"

    /** The steps that need the library and the installed emulators. */
    fun needsLibrary(step: Step): Boolean =
        step == Step.GET_EMULATORS || step == Step.CHOOSE_EMULATORS || step == Step.DONE

    /** The systems of a library's games (the ROM cache's "games"), each once,
     *  in the order they first appear. */
    fun platformsOf(games: String): List<String> {
        val array = JSONArray(games)
        val seen = LinkedHashSet<String>()
        for (i in 0 until array.length()) {
            val platform = array.optJSONObject(i)?.optString("platform").orEmpty()
            if (platform.isNotBlank()) seen.add(platform)
        }
        return seen.toList()
    }

    /** Each system's games in a library (the ROM cache's "games"), in the
     *  order the systems first appear. */
    fun countsOf(games: String): Map<String, Int> {
        val array = JSONArray(games)
        val counts = LinkedHashMap<String, Int>()
        for (i in 0 until array.length()) {
            val platform = array.optJSONObject(i)?.optString("platform").orEmpty()
            if (platform.isNotBlank()) counts[platform] = (counts[platform] ?: 0) + 1
        }
        return counts
    }

    /** Systems in the order of `order` (Library > Emulators'), any others after, by name. */
    fun ordered(platforms: Collection<String>, order: List<String>): List<String> {
        val known = order.filter { it in platforms }
        return known + platforms.filter { it !in order }.distinct().sorted()
    }

    /** The systems with games that nothing installed can play: no RetroArch
     *  for a system it covers, and none of its standalone apps. */
    fun missingEmulators(platforms: List<String>, retroArchInstalled: Boolean,
                         retroArchSystems: Set<String>, standalonesInstalled: Map<String, Int>): List<String> =
        platforms.filter { platform ->
            !(retroArchInstalled && platform in retroArchSystems) &&
                (standalonesInstalled[platform] ?: 0) == 0
        }

    /**
     * The first value of a system's choice row, among `count` installed
     * options: the player's own choice where one is stored, else RetroArch
     * where it's installed (`retroArchIndex`), else the first standalone app.
     * -1 with nothing installed.
     */
    fun defaultIndex(count: Int, storedIndex: Int, retroArchIndex: Int): Int = when {
        count <= 0 -> -1
        storedIndex in 0 until count -> storedIndex
        retroArchIndex in 0 until count -> retroArchIndex
        else -> 0
    }

    /** What the summary says, from what is set now. Names are shown names. */
    data class Facts(
        val romFolder: String?,
        val systems: List<String>,
        val missing: List<String>,
        val saveFolder: String?,
        val screenScraper: String?,
        val esdeFolder: String?,
        /** Null without a second display. */
        val secondScreen: Boolean?,
        val scanning: Boolean = false,
        val automatic: Boolean? = null,
    )

    /** A direct route back to the unfinished step, without blocking Finish. */
    fun recovery(facts: Facts): Step? = when {
        facts.romFolder == null -> Step.ROMS
        facts.scanning -> null
        facts.systems.isEmpty() -> Step.ROMS
        facts.missing.isNotEmpty() -> Step.GET_EMULATORS
        else -> null
    }

    fun summary(facts: Facts): List<String> = buildList {
        add(if (facts.romFolder != null) "ROM folder: ${facts.romFolder}. Change it in Library > Choose ROM Folder."
            else "ROM folder: skipped. Choose it in Library > Choose ROM Folder.")
        val systems = facts.systems.size
        val ready = systems - facts.missing.size
        add(when {
            facts.romFolder == null -> "Emulators: choose a ROM folder first, then Library > Emulators."
            facts.scanning -> "Reading your games… You can finish while the scan continues."
            systems == 0 -> "Emulators: no games found yet. Check the folder layout, then Library > Refresh Library."
            facts.missing.isEmpty() -> "Emulators: ready for " +
                (if (systems == 1) "your system" else "all $systems systems") +
                ". Change them in Library > Emulators."
            else -> "Emulators: $ready of $systems systems ready. Still missing: " +
                facts.missing.joinToString(", ") + ". Get them in Library > Get Apps."
        })
        add(if (facts.saveFolder != null) "Save folder: ${facts.saveFolder}. Change it in Library > Saves & States."
            else "Save folder: skipped (optional). Library > Saves & States.")
        val artwork = listOfNotNull(facts.automatic?.let { if (it) "automatic" else "manual" },
            facts.screenScraper?.let { "ScreenScraper as $it" },
            facts.esdeFolder?.let { "ES-DE folder $it" })
        add(if (artwork.isEmpty()) "Artwork: skipped (optional). Settings > Artwork."
            else "Artwork: ${artwork.joinToString(", ")}. Settings > Artwork.")
        facts.secondScreen?.let { add("Second screen: ${if (it) "on" else "off"}. Settings > Artwork.") }
    }

    const val HINTS = "SELECT opens the menu. START opens Game Options. Choose Launch With for a game's emulator. " +
        "Run setup again from Settings > Setup Wizard."
}
