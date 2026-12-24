package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFastPlanTest {
    private val rows = requireNotNull(javaClass.getResourceAsStream("/fast-scene-and-decoder.tsv"))
        .bufferedReader().useLines { l -> l.filter { !it.startsWith("#") && it.isNotBlank() }.map { it.split('|') }.toList() }
    private fun pcm(at:Long,n:Int)=FloatArray(n){i->(((at+i)%4096)-2048)/4096f}
    private fun rowScenes(v:String)=v.split(';').map{piece->
        val a=piece.split(',').map(String::toDouble)
        StudioSemanticScenes.Scene(a[0],a[1],a[1]-a[0],a[2],a[3])
    }
    private fun crc(p:FloatArray):String=CRC32().apply{
        val buffer=ByteBuffer.allocate(p.size*4).order(ByteOrder.LITTLE_ENDIAN)
        p.forEach{buffer.putFloat(it)}
        update(buffer.array())
    }.value.toString(16).padStart(8,'0')

    @Test fun exactDesktopFastProfilesAreNotBalancedPipelineBounds(){
        assertEquals(StudioClassicFastPlan.Sensitivity.AGGRESSIVE,StudioClassicFastPlan.defaultSensitivity)
        val profiles=rows.filter{it[0]=="P"}
        assertEquals(3,profiles.size)
        for(row in profiles){
            val s=StudioClassicFastPlan.Sensitivity.valueOf(row[1].uppercase())
            val p=StudioClassicFastPlan.profile(s)
            assertEquals(row[2]=="1",s==StudioClassicFastPlan.defaultSensitivity)
            assertEquals(row[3].toDouble(),p.minSceneSeconds,0.0)
            assertEquals(row[4].toDouble(),p.maxSceneSeconds,0.0)
            assertEquals(row[5].toDouble(),p.snapSeconds,0.0)
            assertEquals(row[6].toDouble(),p.clusterThreshold,0.0)
            assertEquals(row[7],p.model)
            assertEquals(row[8].toInt(),p.beamSize)
            assertEquals(row[9].toDouble(),p.patience,0.0)
            assertEquals(row[10]=="1",p.suppressBlank)
            assertEquals(row[11].toDouble(),p.stableSilenceThreshold,0.0)
            assertEquals(row[12].toInt(),p.batchSize)
            assertEquals(row[13].toInt(),p.bestOf)
            assertEquals(row[14].split(',').map(String::toDouble),p.temperature)
            assertEquals(row[15].toDouble(),p.compressionRatioThreshold,0.0)
            assertEquals(row[16].toDouble(),p.logprobThreshold,0.0)
            assertEquals(row[17].toDouble(),p.logprobMargin,0.0)
            assertEquals(row[18].toDouble(),p.noSpeechThreshold,0.0)
            assertEquals(row[19]=="1",p.conditionOnPreviousText)
            assertEquals(row[20],p.suppressTokensPolicy)
            assertEquals(row[21]=="1",p.wordTimestamps);assertEquals(row[22]=="1",p.vad)
            assertEquals(row[23]=="1",p.regroup);assertEquals(row[24],p.language);assertEquals(row[25],p.task)
            assertEquals(s==StudioClassicFastPlan.Sensitivity.BALANCED,p.rawDecodeVerifiedProfile)
        }
    }
    @Test fun independentDesktopPaddedScenesAndLocalDecoderPackingAreExact(){
        val cases=rows.filter{it[0]=="C"};assertEquals(24,cases.size)
        var sceneCount=0;var windowCount=0
        for(row in cases){
            val count=row[2].toLong();val scenes=rowScenes(row[3])
            val expectedSlices=row[4].split(';');val runs=row[5].split(';');val expectedWindows=row[6].split(';')
            val calls=mutableListOf<Int>()
            val prepared=StudioClassicFastPlan.prepareWith(count,::pcm,StudioClassicFastPlan.Sensitivity.BALANCED,
                detect={samples,read,p->
                    assertEquals(count,samples);assertEquals(20.0,p.minSceneSeconds,0.0)
                    assertArrayEquals(pcm(10,32),read(10,32),0f)
                    scenes
                },
                scan={slice,read,consume->
                    calls+=slice.index
                    assertArrayEquals(pcm(slice.startSample,32.coerceAtMost(slice.sampleCount.toInt())),read(0L,32.coerceAtMost(slice.sampleCount.toInt())),0f)
                    val prob=runs[slice.index].split(',').flatMap{r->val p=r.split(':');List(p[0].toInt()){p[1].toFloat()}}.toFloatArray()
                    assertEquals(slice.sampleCount/512+1,prob.size.toLong())
                    val split=prob.size/2
                    if(split>0)consume(0L,prob.copyOfRange(0,split))
                    consume(split.toLong(),prob.copyOfRange(split,prob.size))
                })
            assertEquals(scenes.indices.toList(),calls)
            assertEquals(scenes.size,prepared.scenes.size)
            for((i,entry) in prepared.scenes.withIndex()){
                sceneCount++
                val expected=expectedSlices[i].split(',')
                assertEquals(row[1],expected[0].toDouble(),entry.slice.asrOffsetSeconds,0.0)
                assertEquals(row[1],expected[1].toDouble(),entry.slice.asrEndSeconds,0.0)
                assertEquals(row[1],expected[2].toLong(),entry.slice.startSample)
                assertEquals(row[1],expected[3].toLong(),entry.slice.endSample)
                val actual=entry.decoder.windows.map{w->
                    windowCount++
                    "${w.offsetSamples}:${w.sampleCount}:${crc(prepared.materialize(i,w))}"
                }.joinToString(",").ifEmpty{"-"}
                assertEquals(row[1]+" scene "+i,expectedWindows[i],actual)
                if(entry.decoder.windows.isNotEmpty())assertEquals(0L,entry.decoder.windows.first().offsetSamples)
            }
        }
        assertTrue(sceneCount>40 && windowCount>25)
    }
    @Test fun unsupportedSensitivityFailsBeforeAnyNativeDispatchAndBalancedKeepsSceneBoundaries(){
        val count=32000L
        val scenes=listOf(StudioSemanticScenes.Scene(0.0,1.0,1.0,0.0,.1),
            StudioSemanticScenes.Scene(1.0,2.0,1.0,.1,.1))
        fun prepared(s:StudioClassicFastPlan.Sensitivity)=StudioClassicFastPlan.prepareWith(count,::pcm,s,
            detect={_,_,_->scenes},scan={slice,_,push->
                // First scene silent, second speech: never send the empty scene.
                val p=FloatArray((slice.sampleCount/512+1).toInt()){if(slice.index==0)0f else 1f}
                push(0,p)
            })
        for(s in listOf(StudioClassicFastPlan.Sensitivity.AGGRESSIVE,StudioClassicFastPlan.Sensitivity.CONSERVATIVE)){
            var called=false
            try{StudioClassicFastPlan.runBalancedOnly(prepared(s)){_,_->called=true;7};fail("Silently substituted profile")}
            catch(_:IllegalStateException){}
            assertFalse(called)
        }
        val p=prepared(StudioClassicFastPlan.Sensitivity.BALANCED);val indices=mutableListOf<Int>()
        val raw=StudioClassicFastPlan.runBalancedOnly(p){scene,windows->
            indices+=scene.slice.index
            assertEquals(0L,windows.first().geometry.offsetSamples)
            assertArrayEquals(p.materialize(scene.slice.index,scene.decoder.windows.first()),windows.first().pcm,0f)
            7
        }
        assertEquals(listOf(1),indices)
        assertEquals(listOf(0,1),raw.map{it.slice.index});assertNull(raw[0].raw);assertEquals(7,raw[1].raw)
    }
    @Test fun invalidGeometryIncompleteScanAndCancellationFailWithoutAPlan(){
        val scene=StudioSemanticScenes.Scene(0.0,1.0,1.0,0.0,.1)
        val s=StudioClassicFastPlan.Sensitivity.BALANCED
        fun invalid(body:()->Unit){try{body();fail("Accepted invalid plan")}catch(_:IllegalArgumentException){}catch(_:IllegalStateException){}}
        invalid{StudioClassicFastPlan.prepareWith(16000,::pcm,s,detect={_,_,_->listOf(scene.copy(startPadSec=Double.NaN))},scan={_,_,_->fail("Invalid scene reached VAD")})}
        invalid{StudioClassicFastPlan.prepareWith(16000,::pcm,s,detect={_,_,_->listOf(scene)},scan={_,_,push->push(0,floatArrayOf(1f))})}
        invalid{StudioClassicFastPlan.prepareWith(1_920_001,::pcm,s,detect={_,_,_->fail("Oversized source reached detector");emptyList()},scan={_,_,_->})}
        try{StudioClassicFastPlan.prepareWith(16000,::pcm,s,checkCancelled={throw CancellationException("stop")},detect={_,_,_->fail("Cancelled scan");emptyList()},scan={_,_,_->});fail("Ignored cancellation")}
        catch(_:CancellationException){}
    }
    @Test fun realNativeSemanticModuleUsesFastProfileAndProducesBoundedSlices(){
        // Short synthetic silence cannot need a semantic boundary; actual
        // feature/Ward/silence/scene code, not the injected plan oracle.
        val n=64000L
        for(s in StudioClassicFastPlan.Sensitivity.entries){
            val source=FloatArray(n.toInt())
            val scenes=StudioClassicFastPlan.detectSemantic(n,{at,count->source.copyOfRange(at.toInt(),at.toInt()+count)},s)
            assertEquals(1,scenes.size)
            assertEquals(0L,scenes.first().startSample);assertEquals(n,scenes.first().endSample)
            assertEquals(0.0,scenes.first().asrOffsetSeconds,0.0)
        }
    }

    @Test fun realRawDispatchRequiresExactExistingModelCache(){
        val n=32000L
        val s=StudioClassicFastPlan.Sensitivity.BALANCED
        val p=StudioClassicFastPlan.prepareWith(n,::pcm,s,
            detect={_,_,_->listOf(StudioSemanticScenes.Scene(0.0,2.0,2.0,0.0,.05))},
            scan={slice,_,push->push(0L,FloatArray((slice.sampleCount/512+1).toInt()){1f})})
        assertTrue(p.scenes.single().decoder.windows.isNotEmpty())
        val root=java.nio.file.Files.createTempDirectory("fast-missing-model").toFile()
        try{
            try{StudioClassicFastPlan.decodeRawQa(p,root);fail("Missing ASR cache accepted")}
            catch(_:IllegalArgumentException){}
            assertTrue(root.list()!!.isEmpty())
        }finally{root.deleteRecursively()}
    }
}
