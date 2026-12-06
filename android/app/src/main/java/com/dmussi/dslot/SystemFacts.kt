package com.dmussi.dslot

/**
 * The second screen's system page (D-Slot): what each system is, in a few
 * lines of D-Slot's own, and the words for a shelf's play record. No
 * Android here, so the unit tests can read it.
 */
internal object SystemFacts {
    data class Facts(val maker: String, val year: String, val kind: String,
                     val media: String, val about: String)

    /** A shelf's play record, summed over its games (PlayStats). */
    data class Played(val games: Int = 0, val played: Int = 0, val launches: Int = 0,
                      val playedMs: Long = 0L, val lastTitle: String = "", val lastAt: Long = 0L,
                      val mostTitle: String = "", val mostMs: Long = 0L)

    private val FACTS = mapOf(
        Systems.GB to Facts("Nintendo", "1989", "Handheld", "Cartridge",
            "The grey brick that made handheld gaming a habit: a green-tinted screen, four AA batteries and Tetris in the box."),
        Systems.GBC to Facts("Nintendo", "1998", "Handheld", "Cartridge",
            "The Game Boy in colour, twice as fast and still able to play every original Game Boy cartridge."),
        Systems.GBA to Facts("Nintendo", "2001", "Handheld", "Cartridge",
            "A 32-bit handheld with shoulder buttons and a wide screen, home to a huge library of 2D games."),
        Systems.NES to Facts("Nintendo", "1983", "Console", "Cartridge",
            "The Famicom in Japan and the Nintendo Entertainment System elsewhere: the 8-bit console that revived home video games."),
        Systems.SNES to Facts("Nintendo", "1990", "Console", "Cartridge",
            "Nintendo's 16-bit console, known for its colour, its sound chip and the extra chips some cartridges carried."),
        Systems.N64 to Facts("Nintendo", "1996", "Console", "Cartridge",
            "A 64-bit console built around 3D, with an analog stick on its three-handled controller and four controller ports."),
        Systems.GC to Facts("Nintendo", "2001", "Console", "8 cm optical disc",
            "A compact cube with a carrying handle, small discs and a controller many players still swear by."),
        Systems.SWITCH to Facts("Nintendo", "2017", "Hybrid", "Game card",
            "A tablet with two detachable controllers that plays in the hand or docked to a television."),
        Systems.WII to Facts("Nintendo", "2006", "Console", "12 cm optical disc",
            "A small white console played by pointing and swinging its remote, which brought video games to people who had never held a controller."),
        Systems.NDS to Facts("Nintendo", "2004", "Handheld", "Game card",
            "Two screens, the lower one a touch screen, in a clamshell: one of the best-selling game systems ever made."),
        Systems.N3DS to Facts("Nintendo", "2011", "Handheld", "Game card",
            "The DS's successor, with a top screen that shows 3D without glasses and a circle pad for analog control."),
        Systems.MD to Facts("Sega", "1988", "Console", "Cartridge",
            "The Mega Drive, sold as the Genesis in North America: Sega's 16-bit console and the home of fast arcade-style games."),
        Systems.SMS to Facts("Sega", "1985", "Console", "Cartridge and card",
            "Sega's 8-bit console, the Mark III in Japan, especially loved in Europe and Brazil."),
        Systems.GG to Facts("Sega", "1990", "Handheld", "Cartridge",
            "A colour handheld with a backlit screen, close kin to the Master System, and hungry for batteries."),
        Systems.DC to Facts("Sega", "1998", "Console", "GD-ROM",
            "Sega's last console: a built-in modem, a memory unit with its own little screen, and arcade-perfect games."),
        Systems.PSX to Facts("Sony", "1994", "Console", "CD-ROM",
            "Sony's first console made discs and 3D the norm, and later brought twin analog sticks to its controller."),
        Systems.PS2 to Facts("Sony", "2000", "Console", "DVD-ROM and CD-ROM",
            "The best-selling console ever made: it played DVDs and its predecessor's games, and its library runs to thousands."),
        Systems.PSP to Facts("Sony", "2004", "Handheld", "UMD",
            "A wide-screen handheld that played games, films and music from small discs in a shell."),
        Systems.PCE to Facts("NEC / Hudson Soft", "1987", "Console", "HuCard",
            "The PC Engine, sold as the TurboGrafx-16 in North America: a tiny console whose games came on cards."),
        Systems.NEOGEO to Facts("SNK", "1990", "Console", "Cartridge",
            "Arcade hardware for the home: the same games as the cabinets, on very large and very expensive cartridges."),
        Systems.NGP to Facts("SNK", "1998", "Handheld", "Cartridge",
            "SNK's pocket handheld and its colour successor, with a clicky little stick made for fighting games."),
        Systems.WS to Facts("Bandai", "1999", "Handheld", "Cartridge",
            "A slim handheld from Japan, playable upright or sideways, later in colour."),
        Systems.LYNX to Facts("Atari", "1989", "Handheld", "Game card",
            "The first handheld with a colour screen, backlit and able to flip for left-handed play."),
        Systems.POKEMINI to Facts("Nintendo / The Pokémon Company", "2001", "Handheld", "Cartridge",
            "A tiny handheld with a clock, a shake sensor and rumble, and a handful of small games."),
        Systems.PICO8 to Facts("Lexaloffle", "2015", "Fantasy console", "Cart (a picture file)",
            "A console that only exists as software: 128 by 128 pixels, 16 colours and games small enough to fit in an image."),
    )

    fun of(dir: String): Facts? = FACTS[dir]

    /** "Sony · 1994 · Console". */
    fun headline(facts: Facts?): String =
        facts?.let { listOf(it.maker, it.year, it.kind).joinToString(" · ") }.orEmpty()

    /** One game's record added to its shelf's. */
    fun add(sum: Played, title: String, stats: PlayStats.Stats?): Played {
        val games = sum.games + 1
        if (stats == null || stats.launches <= 0) return sum.copy(games = games)
        val newer = stats.lastPlayed > sum.lastAt
        val more = stats.playedMs > sum.mostMs
        return sum.copy(games = games, played = sum.played + 1, launches = sum.launches + stats.launches,
            playedMs = sum.playedMs + stats.playedMs,
            lastTitle = if (newer) title else sum.lastTitle, lastAt = if (newer) stats.lastPlayed else sum.lastAt,
            mostTitle = if (more) title else sum.mostTitle, mostMs = if (more) stats.playedMs else sum.mostMs)
    }

    /** The page's text: the shelf's numbers, then what the system is. */
    fun text(facts: Facts?, games: Int, played: Played?, date: (Long) -> String): String = buildString {
        appendLine(if (games == 1) "1 game" else "$games games")
        if (played != null && played.played > 0) {
            appendLine("Played: ${played.played} of ${played.games.coerceAtLeast(played.played)}")
            if (played.playedMs > 0) appendLine("Play time: ${PlayStats.duration(played.playedMs)}")
            if (played.lastTitle.isNotBlank()) appendLine("Last played: ${played.lastTitle}, ${date(played.lastAt)}")
            if (played.mostTitle.isNotBlank() && played.mostMs > 0) {
                appendLine("Most played: ${played.mostTitle}, ${PlayStats.duration(played.mostMs)}")
            }
        } else if (games > 0) {
            appendLine("Nothing played from D-Slot yet")
        }
        if (facts != null) {
            appendLine()
            appendLine("Released ${facts.year} by ${facts.maker}")
            appendLine("${facts.kind} · ${facts.media}")
            appendLine()
            append(facts.about)
        }
    }.trimEnd()
}
