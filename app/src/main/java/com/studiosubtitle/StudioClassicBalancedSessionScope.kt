package com.studiosubtitle

/** Non-native scoped lifetime glue. Only the production caller knows the private
 * native entry points and must verify the pinned immutable bundle before opening.
 * Test ports may supply synthetic packets; never considered acoustic inference.
 */
internal object StudioClassicBalancedSessionScope {
    internal class Session internal constructor(
        private val id:Long,
        private val decodeRaw:(Long,FloatArray,()->Unit)->ByteArray,
        private val token:(Int)->ByteArray,
        private val checkCancelled:()->Unit
    ) {
        private val owner=Thread.currentThread()
        private var active=true
        private var decoding=false
        internal fun invalidate(){active=false}

        fun decode(pcm:FloatArray):StudioClassicBalancedWords.CommittedResult {
            check(Thread.currentThread()===owner&&active&&!decoding){"Classic Balanced session is closed, busy or on another thread."}
            decoding=true
            try {
                val snapshot=snapshotPcm(pcm,checkCancelled)
                val payload=decodeRaw(id,snapshot,checkCancelled)
                checkCancelled()
                val a=StudioClassicCommittedAlignment.parse(payload,snapshot.size/160)
                val words=StudioClassicBalancedWords.mapCommitted(a,checkCancelled,token)
                checkCancelled()
                return StudioClassicBalancedWords.CommittedResult(a,words)
            } finally {decoding=false}
        }
    }

    internal fun snapshotPcm(pcm:FloatArray,checkCancelled:()->Unit):FloatArray {
        checkCancelled()
        require(pcm.size in 16..480_000){"Classic Balanced PCM must fit one 30-second window."}
        val snapshot=pcm.copyOf()
        snapshot.forEachIndexed{i,v->
            if(i and 4095==0)checkCancelled()
            require(v.isFinite()&&v in -1f..1f){"Invalid normalized Classic Balanced PCM."}
        }
        return snapshot
    }

    fun <T> use(open:()->Long,decode:(Long,FloatArray,()->Unit)->ByteArray,close:(Long)->Unit,
                token:(Int)->ByteArray,checkCancelled:()->Unit,block:(Session)->T):T {
        var id=0L;var session:Session?=null;var failure:Throwable?=null
        try{
            checkCancelled()
            id=open()
            check(id>0){"Classic Balanced model did not open."}
            // Record returned handle before any further allocation/checkpoint.
            session=Session(id,decode,token,checkCancelled)
            checkCancelled()
            val result=block(session)
            checkCancelled()
            return result
        }catch(t:Throwable){failure=t;throw t}
        finally{
            session?.invalidate()
            if(id>0)try{close(id)}catch(cleanup:Throwable){
                val original=failure
                if(original==null)throw cleanup
                if(original!==cleanup)original.addSuppressed(cleanup)
            }
        }
    }
}
