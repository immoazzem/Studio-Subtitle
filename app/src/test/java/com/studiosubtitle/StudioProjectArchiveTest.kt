package com.studiosubtitle

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class StudioProjectArchiveTest {
    private val rows=listOf(Cue(3011,5007,"午後。","0009"),Cue(53,3319,"朝。","2"),Cue(201,800,"",null))
    private val raw=byteArrayOf(0xff.toByte(),0xfe.toByte())+"0009\r\n00:00:03,011 --> 00:00:05,007\r\n午後。\r\n".toByteArray(Charsets.UTF_16LE)
    private val en=StudioEnglishTrack(studioCueFingerprint(rows),"QA fixture translator",2,
        rows.take(2).map { it.copy(text="English "+it.sourceId) })
    private val data=PortableSubtitleProject("Neutral.srt",rows,raw,en)
    private fun bytes(v:PortableSubtitleProject=data)=ByteArrayOutputStream().also { StudioProjectArchive.write(v,it) }.toByteArray()
    private fun read(b:ByteArray)=StudioProjectArchive.read(b.inputStream())
    private fun rejects(f:()->Unit) { assertTrue("Invalid archive accepted",runCatching(f).isFailure) }

    @Test fun freshAndStaleEnglishRoundTripWithoutSortingOrNormalizing() {
        val got=read(bytes()); assertEquals(rows,got.japanese); assertEquals(en,got.english)
        assertArrayEquals(raw,got.original); assertTrue(got.english!!.matches(got.japanese))
        val edited=rows.mapIndexed { i,c -> if(i==1) c.copy(text="朝です。") else c }
        val stale=read(bytes(data.copy(japanese=edited))); assertEquals(edited,stale.japanese)
        assertEquals(en,stale.english); assertFalse(stale.english!!.matches(stale.japanese))
        assertArrayEquals(raw,stale.original)
    }
    @Test fun optionalTracksAreNotFabricatedAndBlankRowsArePreserved() {
        val v=read(bytes(data.copy(original=null,english=null))); assertNull(v.original); assertNull(v.english); assertEquals(rows,v.japanese)
    }
    @Test fun refusesTruncationBitDamageTrailingDataUnsupportedVersionAndEntryContainers() {
        val b=bytes(); listOf(0,7,b.size-1,b.size/2).forEach { n -> rejects { read(b.copyOf(n)) } }
        rejects { read(b.copyOf().also { it[32]=(it[32].toInt() xor 1).toByte() }) }
        rejects { read(b+1.toByte()) }; rejects { read(b.copyOf().also { it[7]=2 }) }
        rejects { read("PK not a Studio archive".toByteArray()) }
    }
    @Test fun refusesUnreasonableLengthPathTitleOrInvalidAttachedMatchingTranslation() {
        rejects { read(bytes().also { it[8]=0x7f }) }; rejects { bytes(data.copy(title="../outside")) }
        rejects { bytes(data.copy(title="..\\outside")) }; rejects { bytes(data.copy(japanese=emptyList())) }
        rejects { bytes(data.copy(english=en.copy(cues=en.cues.reversed()))) }
        rejects { bytes(data.copy(japanese=listOf(Cue(1,1,"x")))) }
    }
    @Test fun comparisonReadsTheActualDestinationAndDetectsSameLengthChanges() {
        val b=bytes(); val digest=MessageDigest.getInstance("SHA-256").digest(b)
        StudioProjectArchiveDocuments.verifyPublished(b.size,digest,b.inputStream()){}
        for(bad in listOf(b.copyOf(b.size-1),b+1.toByte(),b.copyOf().also { it[20]=0x3c })) {
            rejects { StudioProjectArchiveDocuments.verifyPublished(b.size,digest,bad.inputStream()){} }
        }
    }
}
