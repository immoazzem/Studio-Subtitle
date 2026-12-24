package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFastSensitivityDispatchTest {
    private fun prepared(s:StudioClassicFastPlan.Sensitivity):StudioClassicFastPlan.Prepared =
        StudioClassicFastPlan.prepareWith(64000L,{_,n->FloatArray(n){.2f}},s,
            detect={_,_,_->listOf(
                StudioSemanticScenes.Scene(0.0,1.5,1.5,0.0,.05),
                StudioSemanticScenes.Scene(1.5,2.5,1.0,.05,.05),
                StudioSemanticScenes.Scene(2.5,4.0,1.5,.05,.05))},
            scan={slice,_,push->
                val p=FloatArray((slice.sampleCount/512+1).toInt()){if(slice.index==1)0f else 1f}
                push(0L,p)
            })
    @Test fun everyVerifiedSensitivityIsExplicitAndNeverSubstituted(){
        val expected=mapOf(
            StudioClassicFastPlan.Sensitivity.CONSERVATIVE to StudioClassicFasterNative.RawSensitivity.CONSERVATIVE,
            StudioClassicFastPlan.Sensitivity.BALANCED to StudioClassicFasterNative.RawSensitivity.BALANCED,
            StudioClassicFastPlan.Sensitivity.AGGRESSIVE to StudioClassicFasterNative.RawSensitivity.AGGRESSIVE)
        assertEquals(0,StudioClassicFasterNative.RawSensitivity.BALANCED.nativeCode)
        assertEquals(1,StudioClassicFasterNative.RawSensitivity.CONSERVATIVE.nativeCode)
        assertEquals(2,StudioClassicFasterNative.RawSensitivity.AGGRESSIVE.nativeCode)
        for((s,want) in expected){
            val p=prepared(s);val calls=mutableListOf<Pair<StudioClassicFasterNative.RawSensitivity,Int>>()
            val rows=StudioClassicFastPlan.runSensitivityQa(p){profile,scene,windows->
                calls+=profile to scene.slice.index
                assertEquals(0L,windows.first().geometry.offsetSamples)
                assertArrayEquals(p.materialize(scene.slice.index,scene.decoder.windows.first()),windows.first().pcm,0f)
                profile
            }
            assertEquals(listOf(want to 0,want to 2),calls)
            assertEquals(listOf(0,1,2),rows.map{it.slice.index})
            assertEquals(want,rows[0].raw);assertNull(rows[1].raw);assertEquals(want,rows[2].raw)
            assertTrue(rows.none{it.subtitleExportAllowed})
        }
    }
    @Test fun everyRealProfileRequiresExactExistingAsrCacheBeforeNative(){
        val root=Files.createTempDirectory("fast-profile-missing-cache").toFile()
        try {
            for(s in StudioClassicFastPlan.Sensitivity.entries){
                try{StudioClassicFastPlan.decodeRawSensitivityQa(prepared(s),root);fail("Missing model accepted")}
                catch(_:IllegalArgumentException){}
            }
            assertTrue(root.list()!!.isEmpty())
        }finally{root.deleteRecursively()}
    }
    @Test fun cancellationBetweenScenesNeverDispatchesTheNextOrReturnsPartialResults(){
        val p=prepared(StudioClassicFastPlan.Sensitivity.AGGRESSIVE)
        var stop=false;var calls=0
        try {
            StudioClassicFastPlan.runSensitivityQa(p,{if(stop)throw CancellationException("stop")}){profile,scene,_->
                assertEquals(StudioClassicFasterNative.RawSensitivity.AGGRESSIVE,profile)
                assertEquals(0,scene.slice.index);calls++;stop=true;7
            }
            fail("Cancelled experiment returned partial results")
        }catch(_:CancellationException){}
        assertEquals(1,calls)
    }
}
