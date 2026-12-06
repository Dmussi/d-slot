package com.dmussi.dslot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetroArchRemoteTest {
    private val main = "/storage/emulated/0/Android/data/com.retroarch.aarch64/files/retroarch.cfg"

    @Test fun aFreshConfigTurnsCommandsOnThenIncludesThePlayersOwn() {
        assertEquals("network_cmd_enable = \"true\"\nnetwork_cmd_port = \"55355\"\n#include \"$main\"\n",
            RetroArchRemote.configText(main))
        assertTrue(RetroArchRemote.configValid(RetroArchRemote.configText(main), main))
    }

    @Test fun whatRetroArchSavedIsKeptInAnyOrder() {
        val saved = "aspect_ratio_index = \"22\"\nnetwork_cmd_enable = \"true\"\n" +
            "network_cmd_port = \"55355\"\nvideo_shader_enable = \"true\"\n#include \"$main\"\n"
        assertTrue(RetroArchRemote.configValid(saved, main))
    }

    @Test fun aConfigThatWouldNotWorkIsPutRightWithoutLosingSettings() {
        val off = "network_cmd_enable = \"false\"\nvideo_shader_enable = \"true\"\n#include \"$main\"\n"
        assertFalse(RetroArchRemote.configValid(off, main))
        val fixed = RetroArchRemote.repairedConfig(off, main)
        assertTrue(RetroArchRemote.configValid(fixed, main))
        assertTrue(fixed.contains("video_shader_enable = \"true\""))
        assertFalse(fixed.contains("\"false\""))
    }

    @Test fun anotherRetroArchsIncludeOrNoneIsNotValid() {
        assertFalse(RetroArchRemote.configValid(RetroArchRemote.configText("/other/retroarch.cfg"), main))
        assertFalse(RetroArchRemote.configValid("", main))
        assertFalse(RetroArchRemote.configValid(
            "network_cmd_enable = \"true\"\n#include \"$main\"\nnetwork_cmd_port = \"55355\"\n", main))
    }

    @Test fun everyButtonHasItsOwnCommand() {
        val commands = RetroArchRemote.SECTIONS.flatMap { it.second }.map { it.command }
        assertEquals(commands.size, commands.toSet().size)
    }
}
