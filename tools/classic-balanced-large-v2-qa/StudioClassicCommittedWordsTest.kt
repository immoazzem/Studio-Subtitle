package com.studiosubtitle

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class StudioClassicCommittedWordsTest {
    private fun f(name:String,frames:Int)=StudioClassicCommittedAlignment.parse(File(name+".cta2").readBytes(),frames)
    @Test fun realTerminalMatchesFullCta1Exactly() {
        val raw=StudioClassicBalancedAlignment.parse(File("actual-neutral-int8.cta1").readBytes(),900)
        val cta2=f("actual-terminal",900)
        val vocab=File("../studio-long-qa/model")
        val expected=StudioClassicBalancedWords.mapVerifiedVocabulary(vocab,raw)
        val actual=StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(vocab,cta2)
        assertSame(cta2,actual.raw);assertEquals(expected.words,actual.words)
        assertEquals(44,actual.words.flatMap{it.ids}.size);assertEquals(41,actual.words.size)
    }
    @Test fun partialNeverLooksUpPendingText() {
        val p=f("partial",201);val seen=mutableListOf<Int>()
        val words=StudioClassicBalancedWords.mapCommitted(p){id->seen+=id;check(id==11);"日".toByteArray()}
        assertEquals(listOf(11),seen); assertEquals(listOf(11),words.flatMap{it.ids})
        assertEquals("日",words.joinToString(""){it.text});assertEquals(listOf(22),p.plan!!.pending)
        assertEquals(listOf(50364,11,50414,50414,22),p.generation.ids)
    }
    @Test fun incompleteUtf8DoesNotPullPendingBytes() {
        val p=f("partial",201);val seen=mutableListOf<Int>()
        val words=StudioClassicBalancedWords.mapCommitted(p){id->seen+=id
            if(id==11)byteArrayOf(0xE3.toByte(),0x81.toByte()) else byteArrayOf(0x82.toByte())
        }
        assertEquals(listOf(11),seen)
        assertEquals("\uFFFD",words.single().text)
        assertEquals(listOf(11),words.single().ids)
    }
    @Test fun explicitAbsentAndPendingOnlyNeverLookUpVocabulary() {
        for((name,n) in listOf("capped" to 201,"substride" to 1,"pending-only" to 8,"empty" to 8)){
            val raw=f(name,n)
            assertTrue(StudioClassicBalancedWords.mapCommitted(raw){error("no lookup allowed")}.isEmpty())
            val mapped=StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(File("missing-vocabulary"),raw)
            assertSame(raw,mapped.raw);assertTrue(mapped.words.isEmpty())
        }
        assertEquals(listOf(11),f("pending-only",8).plan!!.pending)
    }
    @Test fun forgedPlanAndPathFailBeforeAnyVocabularyLookup() {
        val p=f("partial",201);val plan=p.plan!!
        val invalid=listOf(
            p.copy(plan=plan.copy(text=listOf(12))),
            p.copy(plan=plan.copy(pending=emptyList())),
            p.copy(plan=plan.copy(nextFrame=201)),
            p.copy(plan=plan.copy(terminal=true)),
            p.copy(plan=null),p.copy(path=emptyList()),p.copy(probabilities=emptyList()),
            p.copy(probabilities=listOf(Float.NaN)),p.copy(path=p.path.dropLast(1)),
            p.copy(path=p.path.dropLast(1)+listOf(2 to 99)),
            p.copy(frames=200+2),p.copy(generation=p.generation.copy(noSpeech=true)),
            p.copy(generation=p.generation.copy(capped=true)),
            f("capped",201).copy(plan=plan),
            f("pending-only",8).copy(probabilities=listOf(.5f)),
            f("substride",1).copy(path=listOf(0 to 0))
        )
        for(x in invalid){
            var calls=0
            assertThrows(RuntimeException::class.java){StudioClassicBalancedWords.mapCommitted(x){calls++;"bad".toByteArray()}}
            assertEquals(0,calls)
        }
    }
    @Test fun cancellationCheckedBeforeLookup() {
        val p=f("partial",201);var calls=0
        assertEquals("STOP",assertThrows(IllegalStateException::class.java){
            StudioClassicBalancedWords.mapCommitted(p,{throw IllegalStateException("STOP")}){calls++;"x".toByteArray()}
        }.message)
        assertEquals(0,calls)
    }
    @Test fun verifiedVocabularyDoesNotAcceptMissingFileForNonemptyPlan(){
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(File("missing-vocabulary"),f("partial",201))}
    }
}
