package com.fahadali.oneos.core.model

import org.junit.Assert.*
import org.junit.Test

class StageStorageEstimateTest {
    private val image=Images.HYPEROS_HONGKONG
    private val set=PackageSets.HYPER_HK_A16
    private val manifestBytes=1_063_006_951L
    private val profile="s-9925"
    private val marker=StageMarker(205,profile,image.id,set.id,1_796_673_494)
    private fun stage(m:StageMarker?,verified:Boolean)=StageState(emptyList(),emptyList(),false,m,verified)
    @Test fun freshInstallationUsesGeneratedTotalAndFullGuestAllowance(){
        assertEquals(image.rawBytes+manifestBytes+SpaceRule.LAUNCH_BYTES,SpaceRule.toStage(image,set,packageBytes=manifestBytes))
        assertEquals(8L*SpaceRule.GIB,SpaceRule.STAGED_DATA_BYTES);assertEquals(2L*SpaceRule.GIB,SpaceRule.MARGIN_BYTES)
    }
    @Test fun completedDownloadedImageIsNotCountedTwice(){
        assertEquals(image.rawBytes+manifestBytes+SpaceRule.LAUNCH_BYTES,SpaceRule.downloadAndStage(image,set,image.gzBytes,packageBytes=manifestBytes))
    }
    @Test fun partialDownloadCountsRemainingCompressedBytesWhileRawIsExtracted(){
        val existing=image.gzBytes/2
        assertEquals(image.gzBytes-existing+image.rawBytes+manifestBytes+SpaceRule.LAUNCH_BYTES,SpaceRule.downloadAndStage(image,set,existing,packageBytes=manifestBytes))
    }
    @Test fun partialStageCannotReuseUnverifiedPackages(){
        assertFalse(SpaceRule.hasReusableSet(stage(marker,false),profile,image.id,set.id))
        assertEquals(image.rawBytes+manifestBytes+SpaceRule.LAUNCH_BYTES,SpaceRule.toStage(image,set,packageBytes=manifestBytes))
    }
    @Test fun verifiedMatchingSetUsesAtomicSingleFilePeak(){
        assertTrue(SpaceRule.hasReusableSet(stage(marker,true),profile,image.id,set.id))
        assertEquals(image.rawBytes+SpaceRule.REPLACEMENT_PEAK_BYTES+SpaceRule.LAUNCH_BYTES,SpaceRule.toStage(image,set,packageBytes=manifestBytes,reusesVerifiedSet=true))
    }
    @Test fun unrelatedColorOsStageCannotCreditHyperOs(){
        val color=stage(marker.copy(imageId=Images.FIND_X9U_IN_1105.id,setId=PackageSets.X9U_IN_1105_A16.id),true)
        assertFalse(SpaceRule.hasReusableSet(color,profile,image.id,set.id))
        assertEquals(image.rawBytes+manifestBytes+SpaceRule.LAUNCH_BYTES,SpaceRule.toStage(image,set,packageBytes=manifestBytes))
    }
    @Test fun gzipAndExtractedRawCoexistAtPeakAndKeepSafetyAllowance(){
        assertEquals(image.rawBytes+manifestBytes+SpaceRule.LAUNCH_BYTES,SpaceRule.downloadAndStage(image,set,image.gzBytes,packageBytes=manifestBytes))
        assertTrue(SpaceRule.LAUNCH_BYTES>=SpaceRule.STAGED_DATA_BYTES+SpaceRule.MARGIN_BYTES)
    }
}
