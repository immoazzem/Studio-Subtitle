package com.studiosubtitle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Actual app CTA1 parser/pinned vocabulary/grouping/seek/smoothing/serializer on a synthetic legal path. */
object WindowExportFixtureCli {
    @JvmStatic fun main(args:Array<String>) {
        val ids=listOf(50364,38088,1543,50414,50414,6117,3065,17010,1543,50464)
        val textIds=ids.filter{it<50257};val jumps=listOf(0,20,49,65,80,90,99)
        val path=(textIds.indices).flatMap{r->(jumps[r] until jumps[r+1]).map{r to it}}+(6 to 99)
        val b=ByteBuffer.allocate(16+20+ids.size*4+textIds.size*4+path.size*8).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0x31415443).putInt(20+ids.size*4).putInt(textIds.size).putInt(path.size)
        b.putInt(0x314c5443).putInt(0).putInt(ids.size).putFloat(-.1f).putFloat(.2f)
        ids.forEach{b.putInt(it)};textIds.forEach{b.putFloat(.5f)};path.forEach{b.putInt(it.first).putInt(it.second)}
        val aligned=StudioClassicBalancedAlignment.parse(b.array(),200)
        val mapped=StudioClassicBalancedWords.mapVerifiedVocabulary(File(args.single()),aligned)
        val r=StudioClassicBalancedExport.render(mapped,32000)
        check(r.status==StudioClassicBalancedExport.Status.COMPLETE)
        check(r.raw===mapped)
        print(r.srt)
    }
}
