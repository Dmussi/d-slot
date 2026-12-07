package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** What retroachievements.org answers about an account, and what is kept of it. */
class RetroAchievementsTest {
    private val summary = """{"User":"xelnia","ULID":"00003EMFWR7XB8SDPEHB3K56ZQ","TotalPoints":8317,
        "TotalSoftcorePoints":25,"Rank":4616,"RecentlyPlayed":[{"GameID":15758,"Title":"Crazy Kong"}],
        "RecentAchievements":{"15758":{
          "293505":{"ID":293505,"GameID":15758,"GameTitle":"Crazy Kong","Title":"Prodigy of the Arcade",
            "Points":25,"IsAwarded":"1","DateAwarded":"2023-10-27 02:52:34"},
          "293506":{"ID":293506,"GameID":15758,"GameTitle":"Crazy Kong","Title":"Not yet","Points":5,
            "IsAwarded":"0","DateAwarded":null}},
          "1":{"7":{"ID":7,"GameID":1,"GameTitle":"Sonic the Hedgehog","Title":"Ring Collector","Points":5,
            "IsAwarded":"1","DateAwarded":"2024-01-02 10:00:00"}}}}"""

    private val progress = """{"Count":3,"Total":3,"Results":[
        {"GameID":20246,"Title":"~Hack~ Knuckles the Echidna in Sonic the Hedgehog","ConsoleID":1,
         "MaxPossible":0,"NumAwarded":0,"HighestAwardKind":null},
        {"GameID":1,"Title":"Sonic the Hedgehog","ConsoleID":1,"MaxPossible":36,"NumAwarded":36,
         "HighestAwardKind":"mastered"},
        {"GameID":5,"Title":"Pokemon Emerald Version","ConsoleID":5,"MaxPossible":120,"NumAwarded":14,
         "HighestAwardKind":"beaten-softcore"}]}"""

    @Test fun theSummaryGivesPointsRankAndTheLatestUnlocks() {
        val account = RetroAchievements.parseSummary(summary)!!
        assertEquals("xelnia", account.user)
        assertEquals(8317L, account.points)
        assertEquals(4616L, account.rank)
        // Unlocked ones only, the newest first.
        assertEquals(listOf("Ring Collector", "Prodigy of the Arcade"), account.recent.map { it.title })
        assertEquals("Sonic the Hedgehog", account.recent[0].game)
        // A refusal, or anything that isn't an account, is none.
        assertNull(RetroAchievements.parseSummary("""{"message":"Unauthenticated."}"""))
        assertNull(RetroAchievements.parseSummary("<html>"))
    }

    @Test fun theProgressCountsGamesAndAwards() {
        val (games, total) = RetroAchievements.parseProgress(progress)
        assertEquals(3, total)
        assertEquals(RetroAchievements.Game(1, "Sonic the Hedgehog", 1, 36, 36, "mastered"), games[1])
        assertEquals("", games[0].award)
        val account = RetroAchievements.parseSummary(summary)!!.copy(progress = games, fetched = 9L)
        assertEquals(listOf(1, 1, 2, 50), listOf(account.mastered, account.beaten, account.games, account.earned))
        assertEquals(emptyList<RetroAchievements.Game>() to 0, RetroAchievements.parseProgress("oops"))
    }

    @Test fun theKeptCopyRoundTripsWithoutTheKey() {
        val (games, _) = RetroAchievements.parseProgress(progress)
        val account = RetroAchievements.parseSummary(summary)!!.copy(progress = games, fetched = 9L)
        val text = RetroAchievements.encode(account)
        assertEquals(account, RetroAchievements.decode(text))
        // The totals the profile page reads (profile.rs Ra).
        val json = org.json.JSONObject(text)
        assertEquals(listOf(8317L, 1L, 1L, 50L), listOf(json.getLong("points"), json.getLong("mastered"),
            json.getLong("beaten"), json.getLong("earned")))
        assertFalse(text.contains("key", ignoreCase = true))
        assertNull(RetroAchievements.decode("{}"))
    }

    @Test fun titlesMatchAcrossTheirSpellings() {
        assertEquals("thelegendofzelda", RetroAchievements.normal("Legend of Zelda, The (USA) (Rev 1)"))
        assertEquals("thelegendofzeldaalinktothepast",
            RetroAchievements.normal("Legend of Zelda, The - A Link to the Past [!]"))
        assertEquals("sonicandknuckles", RetroAchievements.normal("Sonic & Knuckles"))
        assertEquals("knucklestheechidnainsonicthehedgehog",
            RetroAchievements.normal("~Hack~ Knuckles the Echidna in Sonic the Hedgehog"))
    }

    @Test fun aLibraryGameFindsItsProgress() {
        val (games, _) = RetroAchievements.parseProgress(progress)
        val account = RetroAchievements.Snapshot("x", progress = games)
        assertEquals(1, RetroAchievements.progressFor(account, 1, "Sonic The Hedgehog (USA, Europe)")?.id)
        // A shorter name finds the only game that starts as it does.
        assertEquals(5, RetroAchievements.progressFor(account, 5, "Pokemon Emerald")?.id)
        // Another console's game of the same name isn't it; nor a system without achievements.
        assertNull(RetroAchievements.progressFor(account, 5, "Sonic The Hedgehog"))
        assertNull(RetroAchievements.progressFor(account, null, "Sonic The Hedgehog"))
        assertNull(RetroAchievements.progressFor(account, 1, "Streets of Rage"))
    }

    @Test fun aGamesAchievementsListWhatIsLeftFirst() {
        val game = RetroAchievements.parseGame("""{"ID":1,"Title":"Sonic the Hedgehog","NumAchievements":3,
            "Achievements":{
              "9":{"ID":9,"Title":"That Was Easy","Description":"Complete the first act","Points":3,
                   "DisplayOrder":1,"DateEarned":"2016-03-12 17:47:29","DateEarnedHardcore":"2016-03-12 17:47:29"},
              "10":{"ID":10,"Title":"Ring Hog","Description":"Collect 100 rings","Points":5,"DisplayOrder":2},
              "11":{"ID":11,"Title":"Soft","Description":"x","Points":10,"DisplayOrder":3,
                   "DateEarned":"2020-01-01 00:00:00","DateEarnedHardcore":null}}}""")!!
        assert(game.id == 1 && game.achievements.size == 3)
        assertEquals(listOf("Ring Hog", "That Was Easy", "Soft"), game.listed.map { it.title })
        assertEquals(listOf(false, true, true), game.listed.map { it.earned })
        assertEquals(listOf(false, true, false), game.listed.map { it.hardcore })
        assertEquals("2 of 3 unlocked \u00b7 13 of 18 points", RetroAchievements.summary(game))
        // A game without a set yet, and a reply that isn't a game.
        val none = RetroAchievements.parseGame("""{"ID":7,"Title":"New","Achievements":[]}""")!!
        assertEquals("No achievements for this game yet.", RetroAchievements.summary(none))
        assertNull(RetroAchievements.parseGame("""{"message":"Unauthenticated."}"""))
    }

    @Test fun aSystemsGameListFindsAGameNeverPlayed() {
        val games = RetroAchievements.parseGameList("""[
            {"Title":"Advanced Busterhawk: Gley Lancer","ID":3684,"ConsoleID":1,"NumAchievements":44},
            {"Title":"Valkyrie Profile","ID":11255,"ConsoleID":12,"NumAchievements":90},
            {"Title":"Empty","ID":5,"ConsoleID":12,"NumAchievements":0}]""")
        assertEquals(listOf(3684 to "Advanced Busterhawk: Gley Lancer", 11255 to "Valkyrie Profile"), games)
        assertEquals(11255, RetroAchievements.pick(games, "Valkyrie Profile (USA) (Disc 1)") { it.second }?.first)
        assertNull(RetroAchievements.pick(games, "Star Ocean") { it.second })
        // Kept for a week with its date.
        assertEquals(42L to games, RetroAchievements.decodeGameList(RetroAchievements.encodeGameList(games, 42L)))
        assertEquals(emptyList<Pair<Int, String>>(), RetroAchievements.parseGameList("{}"))
    }

    @Test fun theLineSaysHowFar() {
        assertEquals("Achievements: 36 of 36 (mastered)",
            RetroAchievements.line(RetroAchievements.Game(1, "Sonic", 1, 36, 36, "mastered")))
        assertEquals("Achievements: 14 of 120 (beaten)",
            RetroAchievements.line(RetroAchievements.Game(5, "Emerald", 5, 14, 120, "beaten-softcore")))
        assertEquals("Achievements: 3 of 40", RetroAchievements.line(RetroAchievements.Game(9, "x", 1, 3, 40, "")))
        assertEquals("Achievements: none for this game yet",
            RetroAchievements.line(RetroAchievements.Game(9, "x", 1, 0, 0, "")))
    }
}
