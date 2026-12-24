package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterNativeQaTest {
    private fun fixture()=requireNotNull(javaClass.getResourceAsStream("/faster-wire-fixture.bin")).use{it.readBytes()}
    private fun geom()=listOf(StudioClassicFasterPacket.Geometry(0,320),StudioClassicFasterPacket.Geometry(320,16000),
        StudioClassicFasterPacket.Geometry(16320,512))
    private fun packet()=StudioClassicFasterPacket.parse(fixture(),geom())

    @Test fun mandatoryModelVerificationBeforeDispatchEvenForTestSeam(){
        val root=Files.createTempDirectory("faster-qa-incomplete").toFile()
        try{
            var called=false
            fun noDispatch(path:String,offsets:LongArray,pcm:Array<FloatArray>,cancel:()->Unit):ByteArray{
                called=true;return fixture()
            }
            val g=StudioClassicFasterPacket.Geometry(0,320)
            val normal=StudioClassicFasterNative.Prepared(g,FloatArray(320))
            try{StudioClassicFasterNative.decodeVerifiedWith(root,listOf(normal),dispatch=::noDispatch);fail("accepted absent model")}
            catch(_:IllegalArgumentException){}
            assertFalse(called)
            val invalid=StudioClassicFasterNative.Prepared(g,FloatArray(320){Float.NaN})
            try{StudioClassicFasterNative.decodeVerifiedWith(root,listOf(invalid),dispatch=::noDispatch);fail("accepted invalid PCM")}
            catch(_:IllegalArgumentException){}
            assertFalse(called)
            // Lease must release on validation failure, not block later coordinated repair.
            assertEquals(7,StudioClassicCacheLease.mutate(root){7})
        }finally{root.deleteRecursively()}
    }
    @Test fun packetTimedRowsKeepCommittedIdsAndRetainDeferredRaw(){
        val p=packet()
        val words=StudioClassicFasterNative.timed(p,{i-> when(i){10->"庭";20->"空";else->error("unexpected token")}.toByteArray()})
        assertEquals(listOf(10,20),words.flatMap{s->s.words.flatMap{it.ids}})
        assertEquals(listOf(21),p.rows[1].deferredText)
        assertEquals(p.rows.flatMap{it.input.segments},words.map{it.raw})
    }
    private fun plan(g:List<StudioClassicFasterPacket.Geometry>)=StudioClassicFasterPlan.Plan(g.map{x->
        StudioClassicFasterPlan.Window(x.offsetSamples,x.sampleCount,
            listOf(StudioSileroV6Spans.Span(x.offsetSamples,x.offsetSamples+x.sampleCount)))
    },g.sumOf{it.sampleCount.toLong()})

    @Test fun generatedRawHypothesesKeepDeferredBytesWithoutReplacement(){
        val p=packet()
        val h=StudioClassicFasterNative.rawHypotheses(p,{i->when(i){
            10->"庭".toByteArray();20->"空".toByteArray();21->byteArrayOf(0xe3.toByte());else->error("unexpected")
        }})
        assertEquals("庭",h[0].utf8Text);assertNull(h[1].utf8Text)
        assertArrayEquals("空".toByteArray()+byteArrayOf(0xe3.toByte()),h[1].bytes)
        assertEquals("",h[2].utf8Text)
    }
    @Test fun deferredTextBlocksLaterModelAndNoSpeechStaysSilent(){
        val p=packet()
        val words=StudioClassicFasterNative.timed(p,{i-> when(i){10->"庭";20->"空";else->error("unexpected token")}.toByteArray()})
        val prep=StudioClassicFasterQa.SourceQa(16832,plan(geom()),StudioClassicFasterNative.RawQa(p,words),FloatArray(16832))
        val r=StudioClassicFasterQa.finishIndependent(prep,{fail("Second detector invoked on deferred raw");floatArrayOf()})
        assertEquals(StudioClassicFasterQa.Gate.DEFERRED_RAW_TEXT,r.gate)
        assertEquals(listOf(21),r.source.raw!!.packet.rows[1].deferredText)
        assertNull(r.sourceTimeline);assertNull(r.rawRegroup);assertFalse(r.subtitleExportAllowed)
        val silent=StudioClassicFasterQa.SourceQa(512,StudioClassicFasterPlan.Plan(emptyList(),0),null,FloatArray(512))
        val no=StudioClassicFasterQa.finishIndependent(silent,{fail("Second detector invoked on silence");floatArrayOf()})
        assertEquals(StudioClassicFasterQa.Gate.NO_SPEECH_PLAN,no.gate);assertFalse(no.subtitleExportAllowed)
    }
    @Test fun validSourceStillFailsClosedOnUnimplementedDialogueAndOverhangCannotReachPrefix(){
        val p=StudioClassicFasterPacket.Batch(listOf(packet().rows.first()))
        val seg=p.rows.single().input.segments.single()
        fun result(end:Double):StudioClassicFasterQa.Diagnostic{
            val w=StudioClassicFasterWordTiming.Word(listOf(10),"庭",0.0,end,.75)
            val timed=listOf(StudioClassicFasterWordTiming.Segment(seg,listOf(w),0.0,end))
            val source=StudioClassicFasterQa.SourceQa(320,plan(geom().take(1)),StudioClassicFasterNative.RawQa(p,timed),FloatArray(320))
            return StudioClassicFasterQa.finishIndependent(source,{floatArrayOf(1f)})
        }
        val good=result(.02)
        assertEquals(StudioClassicFasterQa.Gate.MISSING_JAPANESE_MERGE_PHASES,good.gate)
        assertEquals("庭",good.rawRegroup!!.cues.single().text)
        assertEquals("庭",good.japanesePrefix!!.raw.single().text)
        assertFalse(good.subtitleExportAllowed)
        val bad=result(.04)
        assertEquals(StudioClassicFasterQa.Gate.UNSAFE_TIMELINE,bad.gate)
        assertNotNull(bad.sourceTimeline)
        assertNull(bad.rawRegroup);assertNull(bad.japanesePrefix);assertFalse(bad.subtitleExportAllowed)
    }
}
