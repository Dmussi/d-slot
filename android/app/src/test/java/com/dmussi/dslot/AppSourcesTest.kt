package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSourcesTest {
    private val pack = """
        {"apps":[
          {"id":"org.azahar_emu.azahar","url":"https://github.com/azahar-emu/azahar","author":"azahar-emu",
           "name":"Azahar","preferredApkIndex":0,"categories":["Emulator"],"allowIdChange":false,
           "overrideSource":"GitHub",
           "additionalSettings":"{\"apkFilterRegEx\":\"vanilla\",\"invertAPKFilter\":false,\"about\":\"3DS emulator\"}"},
          {"id":"org.ppsspp.ppsspp","url":"https://www.ppsspp.org/download/","author":"","name":"PPSSPP",
           "categories":["Emulator"],"overrideSource":"HTML",
           "additionalSettings":"{\"customLinkFilterRegex\":\"\\\\/[0-9]+(?:_[0-9]+){1,2}\\\\/ppsspp\\\\.apk$\",\"requestHeader\":[{\"requestHeader\":\"User-Agent: Obtainium/1.0\"}],\"versionExtractionRegEx\":\"\\\\/(?:(?:([0-9]+)_([0-9]+)\\\\/ppsspp\\\\.)|(?:([0-9]+)_([0-9]+)_([0-9]+)\\\\/ppsspp(\\\\.)))apk$\",\"matchGroupToUse\":\"${'$'}1${'$'}3.${'$'}2${'$'}4${'$'}6${'$'}5\"}"}
        ],"settings":{}}
    """.trimIndent()

    @Test fun readsObtainiumExports() {
        val apps = AppSources.parse(pack)
        assertEquals(listOf("Azahar", "PPSSPP"), apps.map { it.name })
        assertEquals("vanilla", apps[0].apkFilter)
        assertEquals("3DS emulator", apps[0].about)
        assertEquals(listOf("Emulator"), apps[0].categories)
        assertEquals(listOf("User-Agent" to "Obtainium/1.0"), apps[1].headers)
    }

    @Test fun picksTheDevicesApk() {
        val files = listOf(
            "azahar-2123-android-googleplay.apk" to "g",
            "azahar-2123-android-vanilla.apk" to "v",
            "azahar-2123-windows.zip" to "w")
        assertEquals("v", AppSources.pickApk(files, "vanilla", false, 0, listOf("arm64-v8a")))
        val abis = listOf("app-armeabi-v7a.apk" to "32", "app-arm64-v8a.apk" to "64",
            "app-x86_64.apk" to "x", "app-universal.apk" to "u")
        assertEquals("64", AppSources.pickApk(abis, "", false, 0, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("u", AppSources.pickApk(abis, "", false, 0, listOf("riscv64")))
        assertNull(AppSources.pickApk(listOf("a.zip" to "z"), "", false, 0, listOf("arm64-v8a")))
    }

    @Test fun pullsVersionsOutLikeObtainium() {
        val ppsspp = AppSources.parse(pack)[1]
        assertEquals("1.19.3", AppSources.version(ppsspp, "https://www.ppsspp.org/files/1_19_3/ppsspp.apk"))
        assertEquals("1.18", AppSources.version(ppsspp, "https://www.ppsspp.org/files/1_18/ppsspp.apk"))
    }

    @Test fun findsAndOrdersLinks() {
        val html = """<a href="/files/1_9_2/ppsspp.apk">old</a> <a href='/files/1_19_3/ppsspp.apk'>new</a>
            <a href="http://insecure/x.apk">no</a>"""
        val links = AppSources.links(html, "https://www.ppsspp.org/download/", false, false).map { it.first }
        assertEquals(2, links.size)
        assertEquals("https://www.ppsspp.org/files/1_19_3/ppsspp.apk",
            AppSources.order(links, false, false, false).last())
    }

    @Test fun findsAddressesOutsideLinks() {
        val html = """<a class=btn href=https://dl.example.org/releases/2609b/app-2609b.apk>Android</a>
            <script>var u = "https:\/\/dl.example.org\/releases\/2609a\/app-2609a.apk";</script>"""
        assertTrue(AppSources.links(html, "https://example.org/download/", false, false).isEmpty())
        val all = AppSources.links(html, "https://example.org/download/", false, true).map { it.first }
        assertEquals(listOf("https://dl.example.org/releases/2609b/app-2609b.apk",
            "https://dl.example.org/releases/2609a/app-2609a.apk"), all)
    }

    @Test fun addsAnAppByItsAddress() {
        val gh = AppSources.customEntry("github.com/rommapp/argosy-launcher/releases/latest")!!
        assertEquals("https://github.com/rommapp/argosy-launcher", gh.getString("url"))
        assertEquals("argosy-launcher", gh.getString("name"))
        assertEquals("GitHub", gh.getString("overrideSource"))
        val app = AppSources.parse("[$gh]").single()
        assertEquals(listOf(AppSources.MY_APPS), app.categories)
        assertEquals("", app.id)
        assertEquals("org.schabi.newpipe",
            AppSources.customEntry("https://f-droid.org/en/packages/org.schabi.newpipe/")!!.getString("id"))
        assertEquals("HTML", AppSources.customEntry("https://example.org/download/")!!.getString("overrideSource"))
        assertNull(AppSources.customEntry("github.com/onlyowner"))
        assertNull(AppSources.customEntry("not an address"))
        assertNull(AppSources.customEntry("http://insecure.example.org/app"))
    }

    @Test fun comparesVersions() {
        assertTrue(AppSources.newer("v2.1.0", "2.0.9"))
        assertTrue(AppSources.newer("2123", "2122.1"))
        assertFalse(AppSources.newer("v2.1.0", "2.1.0"))
        assertFalse(AppSources.newer("v2.1", "2.1.0-abc"))
        assertFalse(AppSources.newer("nightly", "1.0"))
    }

    @Test fun listAddresses() {
        assertEquals("https://raw.githubusercontent.com/RJNY/Obtainium-Emulation-Pack/main/x.json",
            AppSources.listUrl("https://github.com/RJNY/Obtainium-Emulation-Pack/blob/main/x.json"))
        assertEquals("https://example.com/apps.json", AppSources.listUrl("example.com/apps.json"))
        assertNull(AppSources.listUrl("http://example.com/apps.json"))
        assertNull(AppSources.listUrl("not a url"))
    }

    @Test fun retroArchNightlyIsBuiltInAndPicksTheNewestDatedBuild() {
        val app = AppSources.parse(AppSources.BUILT_IN).single()
        assertEquals("com.retroarch.aarch64", app.id)
        val page = """
            <a href="https://buildbot.libretro.com/nightly/android/RetroArch_aarch64.apk">RetroArch_aarch64.apk</a>
            <a href="https://buildbot.libretro.com/nightly/android/2026-12-06-RetroArch_aarch64.apk">a</a>
            <a href="https://buildbot.libretro.com/nightly/android/2026-11-23-RetroArch_aarch64.apk">b</a>
            <a href="https://buildbot.libretro.com/nightly/android/2026-12-06-RetroArch_ra32.apk">c</a>
        """.trimIndent()
        val links = AppSources.links(page, app.url, false, false).map { it.first }
            .filter { Regex(app.linkFilter).containsMatchIn(it) }
        val apk = AppSources.order(links, app.lastSegment, app.reverseSort, app.skipSort).last()
        assertEquals("https://buildbot.libretro.com/nightly/android/2026-12-06-RetroArch_aarch64.apk", apk)
        assertEquals("2026-12-06", AppSources.version(app, apk))
    }
}
