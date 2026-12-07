package com.fahadali.oneos.core.root

import org.junit.Assert.assertTrue
import org.junit.Test

class RootScriptTest {
    @Test
    fun hyperOsLauncherUsesDedicatedStageAndLegacyPath() {
        val command = RootScript.launcher(
            RootScript.Verb.RECOVER,
            emptyList(),
            "a".repeat(64),
            128,
            RootScript.Layout.HYPEROS,
        )
        assertTrue(command.contains("S=/data/local/tmp/oneos-hyperos"))
        assertTrue(command.contains("L=/data/local/tmp/oneos-hyperos-legacy"))
        assertTrue(command.contains("oneos-hyperos/bin/oneos_root.sh"))
    }

    @Test
    fun normalLauncherKeepsOriginalStage() {
        val command = RootScript.launcher(
            RootScript.Verb.RECOVER,
            emptyList(),
            "a".repeat(64),
            128,
            RootScript.Layout.PHONE,
        )
        assertTrue(command.contains("S=/data/local/tmp/oneos"))
        assertTrue(command.contains("L=/data/local/tmp/lineage_stage"))
    }
}
