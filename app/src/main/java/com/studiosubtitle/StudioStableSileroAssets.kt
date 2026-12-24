package com.studiosubtitle

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.CancellationException

/** Separate official Stable-ts second silence candidate; only prepared after the
 * user confirms the debug-only Faster QA action. No initial VAD model reuse. */
internal object StudioStableSileroAssets {
    const val revision="446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4"
    const val leaf="stable-silero.onnx"
    const val bytes=2_204_103L
    const val source="https://raw.githubusercontent.com/snakers4/silero-vad/$revision/src/silero_vad/data/silero_vad.onnx"
    fun destination(appFiles:File)=File(File(appFiles,"classic-stable-silero-models/$revision"),leaf)
    fun prepare(appFiles:File,checkCancelled:()->Unit,progress:(Float)->Unit):File=
        prepareWith(appFiles,checkCancelled,progress){ read->
            val connection=URL(source).openConnection() as HttpURLConnection
            try{
                connection.instanceFollowRedirects=false
                connection.connectTimeout=15000;connection.readTimeout=15000
                connection.setRequestProperty("Accept-Encoding","identity")
                check(connection.responseCode==HttpURLConnection.HTTP_OK){"Pinned Stable-ts silence model download failed."}
                connection.inputStream.use(read)
            }finally{connection.disconnect()}
        }
    internal fun prepareWith(appFiles:File,checkCancelled:()->Unit,progress:(Float)->Unit,
                              withInput:((InputStream)->Unit)->Unit):File{
        checkCancelled()
        val dest=destination(appFiles);val root=requireNotNull(dest.parentFile)
        check(root.isDirectory||root.mkdirs())
        require(Files.isDirectory(root.toPath(),LinkOption.NOFOLLOW_LINKS))
        if(dest.exists()){
            try{StudioStableSileroOrt.verifiedBytes(dest,checkCancelled);return dest}
            catch(c:CancellationException){throw c}
            catch(_:Exception){/* Never load invalid cached bytes. Repair only with verified complete stage. */}
        }
        val stage=File(root,".partial-${UUID.randomUUID()}")
        check(stage.createNewFile())
        try{
            withInput { input->
                FileOutputStream(stage).use{output->
                    VerifiedModelCopy.copyVerified(input,output,bytes,StudioStableSileroOrt.MODEL_SHA,checkCancelled){n,_->
                        progress((n.toDouble()/bytes).toFloat())
                    }
                    output.fd.sync()
                }
            }
            StudioStableSileroOrt.verifiedBytes(stage,checkCancelled)
            checkCancelled()
            Files.move(stage.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            return dest
        }finally{stage.delete()}
    }
}
