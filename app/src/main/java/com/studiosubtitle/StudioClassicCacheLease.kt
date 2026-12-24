package com.studiosubtitle

import java.io.File

/**
 * In-process guard for coordinated cache users. Read lease spans actual model
 * load/decode/close and verified vocabulary use. Cache replacement must acquire
 * a mutation lease; fail without waiting when a model is active.
 *
 * This is not a filesystem-wide or cross-process lock. Callers must use the
 * app-private cache and coordinate every clear/repair path through this guard.
 */
internal object StudioClassicCacheLease {
    private data class State(var readers:Int=0,var mutating:Boolean=false)
    private val lock=Any()
    private val states=HashMap<String,State>()

    // Resolve parent aliases, not a possibly-corrupt destination symlink:
    // replacement deletes/replaces the named entry, not its link target.
    private fun key(directory:File):String {
        val path=directory.absoluteFile
        require(path.name.isNotEmpty()&&path.name!="."&&path.name!="..")
        val parent=requireNotNull(path.parentFile).canonicalFile
        return File(parent,path.name).path
    }

    fun <T> read(directory:File,checkCancelled:()->Unit={},block:()->T):T {
        checkCancelled()
        val k=key(directory)
        synchronized(lock){
            val existing=states[k]
            check(existing==null||!existing.mutating){"Classic model cache is being replaced."}
            val s=existing?:State().also{states[k]=it}
            s.readers=Math.addExact(s.readers,1)
        }
        try{checkCancelled();return block()}
        finally{
            synchronized(lock){
                val s=checkNotNull(states[k]);check(s.readers>0&&!s.mutating)
                s.readers--
                if(s.readers==0)states.remove(k)
            }
        }
    }

    fun <T> mutate(directory:File,checkCancelled:()->Unit={},block:()->T):T {
        checkCancelled()
        val k=key(directory)
        synchronized(lock){
            check(states[k]==null){"Classic model cache is in use; retry after the job finishes."}
            states[k]=State(mutating=true)
        }
        try{checkCancelled();return block()}
        finally{
            synchronized(lock){
                val s=checkNotNull(states[k]);check(s.mutating&&s.readers==0)
                states.remove(k)
            }
        }
    }
}
