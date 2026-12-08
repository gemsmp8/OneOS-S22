package com.fahadali.oneos.core.root

import com.fahadali.oneos.core.model.ProbeAudit
import com.fahadali.oneos.core.model.ProbeCommandList
import com.fahadali.oneos.core.model.ProbeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The read-only lists build 2 adds (stage check, installd, log collection):
 * the probe grammar and ProbeAudit's read-only allow-list, like the probe
 * list itself; the app refuses to run a list that fails it.
 */
class ReadOnlyListsTest {
    /** probe/ is in both editions (src/main), root/ and logs/ in OneOS only (src/full). */
    private fun list(path: String) = File(if (path.startsWith("probe/")) Shipped.appAssets else Shipped.fullAssets, path).readText()

    private fun audited(path: String) = ProbeCommandList.parse(list(path)).also { cmds ->
        val p = ProbeAudit.audit(cmds)
        assertTrue("$path audit problems:\n${p.joinToString("\n")}", p.isEmpty())
    }

    @Test
    fun statusListIsReadOnlyAndHasEveryOutputTheParserReads() {
        val cmds = audited("root/status.list")
        assertEquals(StageStatus.OUTPUTS, cmds.associate { it.id to it.target })
        assertTrue(cmds.all { it.kind == ProbeKind.RUN })
    }

    @Test
    fun packagedStatusListKeepsStandardPathsAndRoutesEveryHyperOsStageProbe() {
        val source = list("root/status.list")
        assertEquals(source, StageStatusList.forLayout(source, RootScript.Layout.PHONE))
        assertTrue("standard package must retain its stage", "S=/data/local/tmp/oneos" in source)
        assertTrue("standard package must retain its legacy stage", "/data/local/tmp/lineage_stage" in source)

        val hyperOs = StageStatusList.forLayout(source, RootScript.Layout.HYPEROS)
        assertTrue("HyperOS package must select its own stage", "S=/data/local/tmp/oneos-hyperos" in hyperOs)
        assertTrue("HyperOS package must use only its authorized legacy stage", "/data/local/tmp/oneos-hyperos-legacy" in hyperOs)
        assertFalse("HyperOS package must not inspect the ColorOS stage", "/data/local/tmp/oneos/" in hyperOs)
        assertFalse("HyperOS package must not inspect the original legacy stage", "/data/local/tmp/lineage_stage" in hyperOs)

        val commands = ProbeCommandList.parse(hyperOs).associateBy { it.id }
        val selected = listOf(
            "stage.dir", "stage.list", "stage.marker", "stage.sums", "stage.hashes", "stage.raw",
            "stage.env", "stage.table", "stage.mounts", "stage.loops", "stage.session", "stage.guest",
        )
        for (id in selected) {
            val command = commands[id]?.command ?: error("missing packaged $id probe")
            assertTrue("$id must bind to HyperOS stage", "S=/data/local/tmp/oneos-hyperos" in command)
            assertTrue("$id must fall back only to HyperOS legacy", "/data/local/tmp/oneos-hyperos-legacy" in command)
            assertFalse("$id must not reference ColorOS", "/data/local/tmp/oneos/" in command)
            assertFalse("$id must not reference original legacy", "/data/local/tmp/lineage_stage" in command)
        }
        val old = commands.getValue("stage.old").command
        assertTrue("backup probe must include HyperOS stage backups", "/data/local/tmp/oneos-hyperos.old-*" in old)
        assertTrue("backup probe may include only HyperOS legacy backups", "/data/local/tmp/oneos-hyperos-legacy.old-*" in old)
        assertFalse("backup probe must exclude ColorOS backups", "/data/local/tmp/oneos.old-*" in old)
        assertFalse("backup probe must exclude original legacy backups", "/data/local/tmp/lineage_stage.old-*" in old)

        val oldImages = commands.getValue("stage.old_images").command
        assertTrue("image backup probe must inspect HyperOS backups", "/data/local/tmp/oneos-hyperos.old-*" in oldImages)
        assertFalse("image backup probe must exclude ColorOS backups", "/data/local/tmp/oneos.old-*" in oldImages)
    }

    @Test
    fun hyperosFinalValidationReadsItsMarkerWhenColorOsStageAlsoExists() {
        val shells = TestShell.available()
        org.junit.Assume.assumeTrue("a POSIX shell is needed for the read-only stage probe", shells.isNotEmpty())
        val source = list("root/status.list")
        assertEquals(source, StageStatusList.forLayout(source, RootScript.Layout.PHONE))
        assertEquals(RootScript.Layout.PHONE, RootScript.Layout.forApplicationId("com.fahadali.oneos"))
        assertEquals(RootScript.Layout.HYPEROS, RootScript.Layout.forApplicationId(RootScript.HYPEROS_APPLICATION_ID))
        val profile = com.fahadali.oneos.core.model.Profiles.withHyperOsS22(
            listOf(com.fahadali.oneos.core.model.Profiles.S_9925), on = true,
        ).single()
        val image = com.fahadali.oneos.core.model.Images.HYPEROS_HONGKONG
        val set = com.fahadali.oneos.core.model.PackageSets.HYPER_HK_A16
        val colorImage = com.fahadali.oneos.core.model.Images.FIND_X9U_IN_1105
        val colorSet = com.fahadali.oneos.core.model.PackageSets.X9U_IN_1105_A16
        val temp = java.nio.file.Files.createTempDirectory("oneos-dual-stage").toFile()
        try {
            val colorStage = File(temp, "data/local/tmp/oneos").apply { mkdirs() }
            val hyperStage = File(temp, "data/local/tmp/oneos-hyperos").apply { mkdirs() }
            val colorMarker = com.fahadali.oneos.core.model.StageMarker(205, profile.id, colorImage.id, colorSet.id, 1_796_733_275L).toJson()
            val hyperMarker = com.fahadali.oneos.core.model.StageMarker(204, profile.id, image.id, set.id, 1_796_750_549L).toJson()
            File(colorStage, ".oneos_stage").writeText(colorMarker)
            File(hyperStage, ".oneos_stage").writeText(hyperMarker)

            fun layout(stage: File, legacyName: String) = RootScript.Layout(
                stage.absolutePath,
                File(temp, "data/local/tmp/$legacyName").absolutePath,
                shells.first().path,
                "/proc",
                "0",
                "0:0",
            )
            fun markerFromProbe(selected: RootScript.Layout): String {
                val commands = ProbeCommandList.parse(StageStatusList.forLayout(source, selected))
                assertTrue(ProbeAudit.audit(commands).isEmpty())
                val command = commands.single { it.id == "stage.marker" }.command
                val process = ProcessBuilder(shells.first().path, "-c", command).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                assertTrue("stage marker read timed out", process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(output, 0, process.exitValue())
                return output.trimEnd()
            }

            val colorLayout = layout(colorStage, "lineage_stage")
            assertEquals(colorMarker.trimEnd(), markerFromProbe(colorLayout))
            val hyperLayout = layout(hyperStage, "oneos-hyperos-legacy")
            val preparedMarker = markerFromProbe(hyperLayout)
            assertEquals(hyperMarker.trimEnd(), preparedMarker)
            assertEquals(colorMarker, File(colorStage, ".oneos_stage").readText())

            val fixture = StageFixtures.prepared(profile, image, set, versionCode = 204, guest = "packages com.miui.").toMutableMap()
            fixture["stage.marker"] = preparedMarker
            for (id in listOf("stage.hashes", "stage.table")) {
                fixture[id] = fixture.getValue(id).replace(RootScript.STAGE, hyperLayout.stage)
            }
            val byPath = StageStatus.OUTPUTS.entries.associate { it.value to fixture[it.key] }
            val statuses = StageStatus.OUTPUTS.keys.associateWith { com.fahadali.oneos.core.model.ProbeStatus.OK }
            val finalStatus = StageStatus.parse(statuses, hyperLayout) { byPath[it] }
            assertTrue(finalStatus.complete)
            assertEquals(emptyList<String>(), finalStatus.verify(profile, image, set))
            assertEquals(colorMarker, File(colorStage, ".oneos_stage").readText())
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun installdListIsTheProbesInstalldEntries() {
        val cmds = audited("root/installd.list")
        val probe = ProbeCommandList.parse(list("probe/commands.list")).filter { it.group == "installd interface" }
        assertEquals(probe.map { listOf(it.id, it.kind, it.timeoutSec, it.target, it.command) }, cmds.map { listOf(it.id, it.kind, it.timeoutSec, it.target, it.command) })
    }

    @Test
    fun collectListIsReadOnlyAndNeverTakesRecordingsOrScreenshots() {
        val cmds = audited("logs/collect.list")
        val ids = cmds.map { it.id }
        // The names to remove come first, before any log is read.
        assertEquals(listOf("logs.ssids", "logs.input"), ids.take(2))
        assertTrue(cmds.take(2).all { it.target.startsWith("memory/") })
        for (id in listOf("logs.reason", "logs.current", "logs.stage", "logs.guest", "logs.host", "logs.diag", "logs.capture")) assertTrue(id, id in ids)
        val code = cmds.joinToString("\n") { it.command }
        for (bad in listOf(".mp4", "oneos_rec", ".png", "shot_", "screencap", "/sdcard", "/storage", "PreSharedKey", "psk")) {
            assertFalse("collect.list mentions $bad", code.contains(bad, ignoreCase = true))
        }
        // The Wi-Fi entry prints only the name elements.
        val ssid = cmds.first { it.id == "logs.ssids" }.command
        assertTrue(ssid.contains("grep -h -o -i -E \"name=\\\"[a-z]*ssid\\\".[^<]*\""))
        // Keep the newest evidence even if the optional middle-rotation search is slow,
        // and use fixed strings for that potentially hundreds-of-megabytes scan.
        val capture = cmds.first { it.id == "logs.capture" }.command
        val newest = "for f in \"\$L\"/boot.log \"\$L\"/boot.log.01; do [ -f \"\$f\" ] && printf"
        val middle = "for f in \"\$L\"/boot.log.[0-9][0-9]; do"
        assertTrue(capture.indexOf(newest) in 0 until capture.indexOf(middle))
        assertTrue(capture.contains("grep -q -F -e \"FATAL EXCEPTION\" -e \"am_crash\" -e \"am_anr\" -e \"Fatal signal\""))
        assertFalse(capture.contains("grep -q -E \"FATAL EXCEPTION|am_crash|am_anr|Fatal signal\""))
    }

    @Test
    fun runnerIsTheProbeRunner() {
        assertTrue(ProbeAudit.auditRunner(list("probe/probe.sh")).isEmpty())
    }
}
