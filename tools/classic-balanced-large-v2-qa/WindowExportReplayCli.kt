package com.studiosubtitle
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
/** Host QA replay only. Caller-supplied packet is not evidence of native or CT2 origin. */
object WindowExportReplayCli {
    @JvmStatic fun main(args:Array<String>) {
        require(args.size==3){"Usage: model-dir capture.cta1 sample-count"}
        val n=args[2].toInt()
        require(n in 320..480000 && n%160==0){"Invalid PCM extent"}
        val path=File(args[1]).toPath()
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path) in 36L..20000L){"Invalid local CTA1 file"}
        val bytes=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use{f->
            val max=ByteArray(20001);var offset=0
            while(offset<max.size){val read=f.read(max,offset,max.size-offset);if(read<0)break;require(read>0);offset+=read}
            require(offset in 36..20000){"Invalid CTA1 size"};max.copyOf(offset)
        }
        val packet=StudioClassicBalancedAlignment.parse(bytes,n/160)
        val raw=StudioClassicBalancedWords.mapVerifiedVocabulary(File(args[0]),packet)
        val result=StudioClassicBalancedExport.render(raw,n)
        System.err.println("BALANCED_HOST_REPLAY status="+result.status+" cues="+result.cues.size)
        print(result.srt)
    }
}
